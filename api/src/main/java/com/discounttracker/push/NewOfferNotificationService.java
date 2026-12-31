package com.discounttracker.push;

import com.discounttracker.comparison.BrandComparison;
import com.discounttracker.comparison.BrandComparisonService;
import com.discounttracker.offer.Offer;
import com.discounttracker.offer.OfferComparison;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.HexFormat;
import java.security.MessageDigest;
import java.util.concurrent.ThreadLocalRandom;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

@Service
public class NewOfferNotificationService {
    private static final Logger log = LoggerFactory.getLogger(NewOfferNotificationService.class);
    private static final ZoneId KST = ZoneId.of("Asia/Seoul");
    private final PushProperties properties;
    private final PushStateStore store;
    private final WebPushSender sender;
    private final PushMessageFactory messages;
    private final BrandComparisonService comparisons;
    private final Clock clock;
    private Instant nextRetryAt = Instant.MIN;
    /** 상태를 못 읽어 판정을 미룬 날. 구간 끝 미발송 로그를 한 번만 남기려고 둔다(재시작하면 사라진다). */
    private LocalDate unreadableDate;

    public NewOfferNotificationService(PushProperties properties, PushStateStore store,
            WebPushSender sender, PushMessageFactory messages, BrandComparisonService comparisons, Clock clock) {
        this.properties = properties;
        this.store = store;
        this.sender = sender;
        this.messages = messages;
        this.comparisons = comparisons;
        this.clock = clock;
    }

    /** 발송 구간. 11:00~11:30(KST) 안의 무작위 초에 보낸다. */
    static final LocalTime WINDOW_START = LocalTime.of(11, 0);
    static final LocalTime WINDOW_END = LocalTime.of(11, 30);
    /** 발송 결과를 모아 적는 단위. */
    static final int RECORD_EVERY = 50;

    /** 발송 루프만 잡는다. 관리 API(next, update)가 잡는 this와 나눠 발송 중에도 콘솔이 답한다. */
    private final Object sending = new Object();

    private record Batch(String date, DailyOfferNotification state, List<PushSubscription> subscriptions) {}

    // 무작위 초 단위 예약을 확인한다. 예약과 발송 상태는 재시작 후에도 유지한다.
    @Scheduled(fixedDelay = 1000)
    public void sendDueOffer() {
        synchronized (sending) {
            Batch batch;
            synchronized (this) {
                batch = prepare();
            }
            if (batch != null) deliver(batch);
        }
    }

    /** 보낼지 정하고 시작 표시(started)까지 적는다. 시작 표시가 있으면 관리 API가 대상을 바꾸지 못한다. */
    private Batch prepare() {
        if (!properties.configured()) return null;
        var now = clock.instant().atZone(KST);
        LocalDate day = now.toLocalDate();
        boolean windowOver = !now.isBefore(day.atTime(WINDOW_END).atZone(KST));
        // 못 읽은 채 구간이 끝났거나 날이 바뀌었다. 구간 밖 발송은 하지 않으므로 그날 알림은 나가지 않는다. 한 번만 남긴다.
        if (unreadableDate != null && (windowOver || !unreadableDate.equals(day))) {
            log.error("신규 오퍼 Push 미발송: 발송 구간 끝까지 상태를 읽지 못함 date={}", unreadableDate);
            unreadableDate = null;
        }
        if (windowOver || clock.instant().isBefore(nextRetryAt)) return null;
        // 재시작 시 기존 예약을 사용한다. 11시 이후 처음 켜진 서버는 남은 구간에서 예약한다.
        String date = day.toString();
        DailyOfferNotification state;
        try {
            state = plan(day);
        } catch (UncheckedIOException e) {
            // 켜질 때부터 상태를 못 읽으면 예약도 적지 못한다. 아래의 "못 읽음"과 같게 미룬다.
            postpone(day);
            return null;
        }
        if (state.complete() || state.excluded() || now.toEpochSecond() < state.scheduledEpochSecond()) return null;
        List<BrandComparison> current = comparisons.compare();
        if (state.target() == null) {
            var target = candidates(current).stream().findFirst().orElse(null);
            state = new DailyOfferNotification(state.scheduledEpochSecond(), target, target == null);
            store.saveDailyOffer(date, state);
        }
        if (state.complete()) return null;
        if (!replacementCandidates(current).contains(state.target())) {
            // 이력 reload로 신규가 아니게 됐거나 금액이 바뀌었다. 자동 선택이면 다시 고르고, 사람이 고른 것이면 멈춘다.
            var again = state.overridden() ? null : candidates(current).stream().findFirst().orElse(null);
            log.warn("신규 오퍼 Push 대상이 후보에서 빠졌다: date={} target={} replacement={}", date, state.target(), again);
            if (again == null) {
                store.saveDailyOffer(date, state.completed());
                return null;
            }
            state = new DailyOfferNotification(state.scheduledEpochSecond(), again, false, false, false, state.started());
            store.saveDailyOffer(date, state);
        }
        // 못 읽은 것과 구독 0건을 구조로 가른다. 못 읽었으면 완료도 시작도 적지 않고 다음 주기에 다시 판정한다(#572).
        if (!(store.readActiveSubscriptions() instanceof SubscriptionsRead.Read read)) {
            postpone(day);
            return null;
        }
        unreadableDate = null;
        List<PushSubscription> subscriptions = read.active();
        if (subscriptions.isEmpty()) {
            store.saveDailyOffer(date, state.completed());
            return null;
        }
        state = state.begin();
        store.saveDailyOffer(date, state);
        return new Batch(date, state, subscriptions);
    }

    /** 못 읽은 날을 기억한다. 1초마다 부르므로 경고는 하루에 한 번만 남긴다. */
    private void postpone(LocalDate day) {
        if (day.equals(unreadableDate)) return;
        unreadableDate = day;
        log.warn("신규 오퍼 Push 판정 보류: 상태를 읽지 못함 date={}", day);
    }

    private void deliver(Batch batch) {
        String date = batch.date();
        DailyOfferNotification state = batch.state();
        String notificationId = UUID.nameUUIDFromBytes(("new_offer:" + date).getBytes(StandardCharsets.UTF_8)).toString();
        String base = properties.apiRoot().replaceAll("/$", "");
        boolean complete = true;
        List<PushSubscription> remaining = batch.subscriptions().stream()
                .filter(subscription -> !store.wasDelivered(deliveryKey(date, subscription))).toList();
        // 토큰은 먼저 한 번에, 결과는 RECORD_EVERY건마다 모아 적는다.
        // 적기 전에 멈추면 많아야 RECORD_EVERY명에게 한 번 더 간다. 알림 번호가 같아 화면에서는 앞 알림을 대신한다(sw.js의 tag).
        var tokens = store.createTokens(notificationId, remaining.stream().map(PushSubscription::id).toList(), List.of(), "new_offer");
        List<String> delivered = new ArrayList<>();
        List<PushSubscription> gone = new ArrayList<>();
        for (PushSubscription subscription : remaining) {
            if ((delivered.size() + gone.size()) % RECORD_EVERY == 0) complete &= record(delivered, gone);
            var token = tokens.get(subscription.id());
            try {
                int status = sender.send(subscription, messages.offerPayload(state.target(),
                        base + "/api/push/displayed/" + token.token(),
                        base + "/api/push/click/" + token.token(), notificationId));
                if (status >= 200 && status < 300) delivered.add(deliveryKey(date, subscription));
                else if (status == 404 || status == 410) gone.add(subscription);
                else {
                    complete = false;
                    log.warn("신규 오퍼 Push 전송 실패: subscription={} status={}", subscription.id(), status);
                }
            } catch (RuntimeException e) {
                complete = false;
                log.warn("신규 오퍼 Push 전송 실패: subscription={}", subscription.id(), e);
            }
        }
        complete &= record(delivered, gone);
        if (complete) {
            store.saveDailyOffer(date, state.completed());
            log.info("신규 오퍼 Push 발송 완료: date={} brand={} platform={} amount={} subscriptions={}",
                    date, state.target().brand(), state.target().platform(), state.target().amount(), batch.subscriptions().size());
        } else nextRetryAt = clock.instant().plusSeconds(60);
    }

    private static String deliveryKey(String date, PushSubscription subscription) {
        return "new_offer:" + date + ":" + subscription.id();
    }

    /** 모은 결과를 적고 비운다. 못 적으면 그대로 들고 있다가 다음 번에 함께 적는다. */
    private boolean record(List<String> delivered, List<PushSubscription> gone) {
        try {
            store.recordDeliveries(delivered, gone);
            delivered.clear();
            gone.clear();
            return true;
        } catch (RuntimeException e) {
            log.warn("신규 오퍼 Push 발송 결과를 적지 못했다: 보냄 {}건, 사라진 구독 {}건", delivered.size(), gone.size(), e);
            return false;
        }
    }

    private DailyOfferNotification plan(LocalDate day) {
        long start = day.atTime(WINDOW_START).atZone(KST).toEpochSecond();
        long end = day.atTime(WINDOW_END).atZone(KST).toEpochSecond();
        long earliest = Math.min(end - 1, Math.max(start, clock.instant().getEpochSecond()));
        return store.dailyOffer(day.toString(), ThreadLocalRandom.current().nextLong(earliest, end));
    }

    public synchronized ManagementView next(LocalDate requestedDate) {
        LocalDate day = managementDay(requestedDate);
        return view(day, plan(day));
    }

    public synchronized ManagementView update(LocalDate requestedDate, String mode, String offerId) {
        LocalDate day = managementDay(requestedDate);
        DailyOfferNotification state = plan(day);
        if (!editable(day, state)) throw new ResponseStatusException(HttpStatus.CONFLICT, "발송이 시작되었거나 발송 시간이 종료되었습니다.");
        DailyOfferNotification next;
        if ("replace".equals(mode)) {
            var target = replacementCandidates(comparisons.compare()).stream()
                    .filter(value -> offerId(value).equals(offerId)).findFirst()
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "유효한 신규 할인 후보가 아닙니다."));
            next = new DailyOfferNotification(state.scheduledEpochSecond(), target, false, true, false, false);
        } else if ("exclude".equals(mode)) {
            next = new DailyOfferNotification(state.scheduledEpochSecond(), null, false, false, true, false);
        } else if ("auto".equals(mode)) {
            next = new DailyOfferNotification(state.scheduledEpochSecond(), null, false, false, false, false);
        } else throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "mode는 auto, replace, exclude 중 하나여야 합니다.");
        store.saveDailyOffer(day.toString(), next);
        return view(day, next);
    }

    private LocalDate managementDay(LocalDate requested) {
        if (properties.statePath() == null) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Push 상태 저장 경로가 설정되지 않았습니다.");
        LocalDate today = clock.instant().atZone(KST).toLocalDate();
        if (requested == null) {
            if (!clock.instant().isBefore(today.atTime(WINDOW_END).atZone(KST).toInstant()) || plan(today).complete()) return today.plusDays(1);
            return today;
        }
        if (requested.isBefore(today) || requested.isAfter(today.plusDays(1)))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "오늘 또는 내일의 알림만 조회할 수 있습니다.");
        return requested;
    }

    private boolean editable(LocalDate day, DailyOfferNotification state) {
        return !state.complete() && !state.started()
                && clock.instant().isBefore(day.atTime(WINDOW_END).atZone(KST).toInstant());
    }

    private ManagementView view(LocalDate day, DailyOfferNotification state) {
        List<BrandComparison> current = comparisons.compare();
        var automatic = candidates(current).stream().findFirst().orElse(null);
        var selected = state.excluded() ? null : state.target() == null ? automatic : state.target();
        var choices = replacementCandidates(current).stream().map(value -> new Candidate(offerId(value), value)).toList();
        return new ManagementView(day.toString(), Instant.ofEpochSecond(state.scheduledEpochSecond()).atZone(KST).toString(),
                state.excluded() ? "exclude" : state.overridden() ? "replace" : "auto",
                selected == null ? null : new Candidate(offerId(selected), selected),
                automatic == null ? null : new Candidate(offerId(automatic), automatic), choices,
                editable(day, state), state.started(), state.complete(), properties.configured());
    }

    public record Candidate(String offerId, DailyOfferNotification.Target offer) {}
    public record ManagementView(String date, String scheduledAt, String mode, Candidate selected,
            Candidate automatic, List<Candidate> candidates, boolean editable,
            boolean started, boolean complete, boolean pushConfigured) {}

    public static String offerId(DailyOfferNotification.Target target) {
        try {
            String seed = String.join("\u0000", target.brand(), target.platform(), Integer.toString(target.amount()),
                    Boolean.toString(target.firstCome()), target.firstSeenAt());
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(seed.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }

    static List<DailyOfferNotification.Target> replacementCandidates(List<BrandComparison> brands) {
        return brands.stream().flatMap(brand -> brand.offers().stream()
                .filter(NewOfferNotificationService::eligible).filter(offer -> Boolean.TRUE.equals(offer.isNew()))
                .map(offer -> new DailyOfferNotification.Target(brand.name(), offer.platform(), offer.amount(), offer.firstCome(), offer.firstSeenAt())))
                .distinct().sorted(Comparator.comparingInt(DailyOfferNotification.Target::amount).reversed()
                        .thenComparing(DailyOfferNotification.Target::brand).thenComparing(DailyOfferNotification.Target::platform)).toList();
    }

    static List<DailyOfferNotification.Target> candidates(List<BrandComparison> brands) {
        return brands.stream().flatMap(brand -> {
            Integer best = brand.offers().stream().filter(NewOfferNotificationService::eligible)
                    .map(Offer::amount).max(Integer::compareTo).orElse(null);
            return brand.offers().stream().filter(NewOfferNotificationService::eligible)
                    .filter(offer -> offer.amount().equals(best) && Boolean.TRUE.equals(offer.isNew()))
                    .map(offer -> new DailyOfferNotification.Target(brand.name(), offer.platform(),
                            offer.amount(), offer.firstCome(), offer.firstSeenAt()));
        }).sorted(Comparator.comparingInt(DailyOfferNotification.Target::amount).reversed()
                .thenComparing(DailyOfferNotification.Target::brand)
                .thenComparing(DailyOfferNotification.Target::platform)).toList();
    }

    private static boolean eligible(Offer offer) {
        return offer.amount() != null && offer.amount() > 0
                && OfferComparison.isBestCandidate(offer.certainty(), offer.kind(), offer.soldOut(), offer.platform());
    }
}
