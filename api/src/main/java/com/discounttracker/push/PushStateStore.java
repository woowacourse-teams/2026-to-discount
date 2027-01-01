package com.discounttracker.push;

import com.discounttracker.storage.InterProcessFileLock;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.LinkedHashSet;

/**
 * 푸시 상태 파일. 무중단 배포(#188) 때 두 인스턴스가 같은 파일을 쓰므로(#192) 고치는 메서드는
 * 모두 {@link #mutate}를 거친다: 잠금 파일의 락을 잡고, 디스크를 다시 읽고, 고치고, 쓴다.
 * 시작 때 읽은 메모리를 통째로 쓰면 다른 프로세스의 변경을 지운다. 읽기만 하는 메서드는 락 없이
 * 파일이 바뀐 때만 다시 읽는다(저장이 원자적 교체라 반쪽 파일을 볼 일이 없다).
 */
@Component
public class PushStateStore {
    private static final Logger log = LoggerFactory.getLogger(PushStateStore.class);
    private static final Duration LOCK_TIMEOUT = Duration.ofSeconds(5);

    private final PushProperties properties;
    private final ObjectMapper mapper;
    private final Clock clock;
    private final Duration lockTimeout;
    private State state;
    private FileSignature signature;
    /** 읽기 오류가 이어지는 중인지. 로그를 연속 실패의 첫 건만 error로 남기는 데 쓴다. */
    private volatile boolean readFailing;
    /** 디스크의 상태를 한 번이라도 제대로 읽었거나 파일이 없는 채 시작했나. 아니면 메모리가 비어 있어 손상된 파일을 대신할 수 없다. */
    private boolean memoryIsGood;

    @Autowired
    public PushStateStore(PushProperties properties, ObjectMapper mapper, Clock clock) {
        this(properties, mapper, clock, LOCK_TIMEOUT);
    }

    /** 시험에서 락 대기를 줄이려고 둔다. */
    PushStateStore(PushProperties properties, ObjectMapper mapper, Clock clock, Duration lockTimeout) {
        this.lockTimeout = lockTimeout;
        this.properties = properties;
        this.mapper = mapper;
        this.clock = clock;
        State initial;
        FileSignature initialSignature;
        try {
            initial = load(new State());
            initialSignature = signatureOf();
        } catch (UncheckedIOException e) {
            // 읽기 오류로 앱을 죽이지 않는다. 빈 메모리로 뜨고 signature를 비워 첫 refresh가 다시 읽게 한다.
            // 쓰기는 mutate가 디스크를 다시 읽다 실패해 던지므로 빈 메모리가 디스크를 덮지 않는다(#538).
            log.error("Push 상태를 읽지 못해 빈 상태로 시작한다. 읽기가 되살아나면 다시 읽는다.", e);
            initial = new State();
            initialSignature = null;
        }
        this.state = initial;
        this.signature = initialSignature;
    }

    /** 인증 없는 등록 경로가 저장 파일을 무한히 키우지 못하게 하는 상한. */
    static final int MAX_SUBSCRIPTIONS = 20_000;
    /** 시험에서만 줄인다. */
    int maxSubscriptions = MAX_SUBSCRIPTIONS;

    public synchronized PushSubscription upsert(String endpoint, String p256dh, String auth,
                                                String visitorId, boolean analyticsEnabled) {
        require(endpoint, "endpoint");
        require(p256dh, "p256dh");
        require(auth, "auth");
        require(visitorId, "visitorId");
        // 인증 없는 경로다. 보내지도 못할 주소와 큰 값으로 상한을 채우지 못하게 받을 때 거른다.
        if (!PushEndpointPolicy.isAllowed(endpoint)) throw new IllegalArgumentException("허용되지 않은 Push endpoint");
        if (endpoint.length() > 2048 || p256dh.length() > 256 || auth.length() > 256 || visitorId.length() > 128)
            throw new IllegalArgumentException("구독 값이 너무 길다");
        String id = sha256(endpoint);
        return mutate(s -> {
            Instant now = clock.instant();
            PushSubscription old = s.subscriptions.get(id);
            if (old == null && s.subscriptions.values().stream().filter(PushSubscription::active).count() >= maxSubscriptions)
                throw new IllegalArgumentException("subscription capacity reached");
            PushSubscription saved = new PushSubscription(id, endpoint, p256dh, auth, visitorId,
                    analyticsEnabled, old == null ? now : old.createdAt(), now, true);
            s.subscriptions.put(id, saved);
            return saved;
        });
    }

    public synchronized void remove(String endpoint) {
        mutate(s -> s.subscriptions.remove(sha256(endpoint)));
    }

    public synchronized List<PushSubscription> activeSubscriptions() {
        refresh();
        if (state.subscriptions.values().stream().anyMatch(this::disallowed)) {
            mutate(s -> {
                for (PushSubscription subscription : List.copyOf(s.subscriptions.values())) {
                    if (disallowed(subscription)) {
                        s.subscriptions.put(subscription.id(), new PushSubscription(subscription.id(),
                                subscription.endpoint(), subscription.p256dh(), subscription.auth(),
                                subscription.visitorId(), subscription.analyticsEnabled(),
                                subscription.createdAt(), clock.instant(), false));
                    }
                }
                return null;
            });
        }
        return state.subscriptions.values().stream().filter(PushSubscription::active).toList();
    }

    /**
     * 구독 목록과 함께 "이번에 상태를 읽을 수 있었는지"를 돌려준다. 못 읽었으면 낡은 목록이나 빈 목록을
     * 정상 결과로 착각하지 않도록 {@link SubscriptionsRead.Unreadable}이다(#572). 판정 근거는 읽기 오류
     * 종류로 세우는 {@code readFailing}이고 오류 문구는 보지 않는다.
     */
    public synchronized SubscriptionsRead readActiveSubscriptions() {
        refresh();
        if (readFailing) return new SubscriptionsRead.Unreadable();
        return new SubscriptionsRead.Read(activeSubscriptions());
    }

    private boolean disallowed(PushSubscription subscription) {
        return subscription.active() && !PushEndpointPolicy.isAllowed(subscription.endpoint());
    }

    public synchronized void deactivate(String subscriptionId) {
        refresh();
        if (state.subscriptions.get(subscriptionId) == null) return;
        mutate(s -> {
            PushSubscription old = s.subscriptions.get(subscriptionId);
            if (old == null) return null;
            s.subscriptions.put(subscriptionId, off(old));
            return null;
        });
    }

    /**
     * 배너 상태(banners 칸)를 적기만 한다. 지금 이 상태로 사용자에게 보내지 않는다
     * ({@link BannerNotificationService}). 지우지 않는 이유: 사용자 결정 2026-12-24(#539).
     */
    public synchronized List<BannerNotificationState> observe(Map<String, Boolean> notifyByBanner,
                                                               Map<String, Boolean> immediateByBanner) {
        return mutate(s -> {
            Instant now = clock.instant();
            List<BannerNotificationState> activated = notifyByBanner.entrySet().stream()
                    .filter(entry -> entry.getValue()
                            && !Optional.ofNullable(s.banners.get(entry.getKey()))
                            .map(BannerNotificationState::lastNotify).orElse(false))
                    .map(entry -> new BannerNotificationState(entry.getKey(), true,
                            UUID.randomUUID().toString(), now,
                            Boolean.TRUE.equals(immediateByBanner.get(entry.getKey())), null, null))
                    .toList();
            for (Map.Entry<String, Boolean> entry : notifyByBanner.entrySet()) {
                BannerNotificationState activation = activated.stream()
                        .filter(value -> value.bannerId().equals(entry.getKey())).findFirst().orElse(null);
                if (activation != null) {
                    s.banners.put(entry.getKey(), activation);
                } else {
                    BannerNotificationState old = s.banners.get(entry.getKey());
                    s.banners.put(entry.getKey(), new BannerNotificationState(entry.getKey(),
                            entry.getValue(), old == null ? null : old.activationId(),
                            old == null ? null : old.activatedAt(),
                            old != null && old.immediateRequested(),
                            old == null ? null : old.immediateDispatchedAt(),
                            old == null ? null : old.digestDispatchedAt()));
                }
            }
            return activated;
        });
    }

    public synchronized List<BannerNotificationState> pending() {
        refresh();
        return state.banners.values().stream()
                .filter(BannerNotificationState::lastNotify)
                .filter(value -> value.activatedAt() != null)
                .filter(value -> value.immediateDispatchedAt() == null && value.digestDispatchedAt() == null)
                .toList();
    }

    public synchronized PushTrackingToken createToken(String notificationId, String subscriptionId,
                                                       List<String> bannerIds, String deliveryType) {
        return createTokens(notificationId, List.of(subscriptionId), bannerIds, deliveryType).get(subscriptionId);
    }

    /** 여러 구독의 토큰을 한 번에 적는다. */
    public synchronized Map<String, PushTrackingToken> createTokens(String notificationId, List<String> subscriptionIds,
                                                                    List<String> bannerIds, String deliveryType) {
        Map<String, PushTrackingToken> created = new LinkedHashMap<>();
        Instant expiresAt = clock.instant().plus(RETENTION);
        for (String subscriptionId : subscriptionIds) {
            created.put(subscriptionId, new PushTrackingToken(UUID.randomUUID().toString().replace("-", ""),
                    notificationId, subscriptionId, List.copyOf(bannerIds), deliveryType, expiresAt, false, false));
        }
        if (created.isEmpty()) return created;
        mutate(s -> {
            created.values().forEach(token -> s.tokens.put(token.token(), token));
            return null;
        });
        return created;
    }

    /**
     * 발송 결과를 모아 한 번에 적는다. 보낸 표시를 남기고, 사라진 구독은 끈다.
     * 보낸 뒤 적기 전에 다시 등록한 구독(updatedAt이 달라짐)은 끄지 않는다.
     */
    public synchronized void recordDeliveries(List<String> deliveryKeys, List<PushSubscription> gone) {
        if (deliveryKeys.isEmpty() && gone.isEmpty()) return;
        mutate(s -> {
            if (s.delivered == null) s.delivered = new LinkedHashSet<>();
            s.delivered.addAll(deliveryKeys);
            for (PushSubscription sent : gone) {
                PushSubscription now = s.subscriptions.get(sent.id());
                if (now != null && Objects.equals(now.updatedAt(), sent.updatedAt())) s.subscriptions.put(now.id(), off(now));
            }
            return null;
        });
    }

    private PushSubscription off(PushSubscription old) {
        return new PushSubscription(old.id(), old.endpoint(), old.p256dh(), old.auth(), old.visitorId(),
                old.analyticsEnabled(), old.createdAt(), clock.instant(), false);
    }

    public synchronized boolean wasDelivered(String deliveryKey) {
        refresh();
        return state.delivered != null && state.delivered.contains(deliveryKey);
    }

    public synchronized DailyOfferNotification dailyOffer(String date, long scheduledEpochSecond) {
        refresh();
        if (state.dailyOffers != null && state.dailyOffers.get(date) != null) return state.dailyOffers.get(date);
        return mutate(s -> {
            if (s.dailyOffers == null) s.dailyOffers = new LinkedHashMap<>();
            return s.dailyOffers.computeIfAbsent(date,
                    d -> new DailyOfferNotification(scheduledEpochSecond, null, false));
        });
    }

    public synchronized void saveDailyOffer(String date, DailyOfferNotification value) {
        mutate(s -> {
            if (s.dailyOffers == null) s.dailyOffers = new LinkedHashMap<>();
            s.dailyOffers.put(date, value);
            return null;
        });
    }

    public synchronized void markDelivered(String deliveryKey) {
        mutate(s -> {
            if (s.delivered == null) s.delivered = new LinkedHashSet<>();
            s.delivered.add(deliveryKey);
            return null;
        });
    }

    public synchronized Optional<TrackingContext> track(String token, String eventType) {
        // 공개 엔드포인트라 아무 토큰이나 온다. 쓸 게 없으면 락도 쓰기도 없이 돌아간다.
        // 노출·클릭 표시는 false에서 true로만 바뀌므로 낡은 메모리가 "이미 됨"이라 해도 틀리지 않는다.
        refresh();
        if (!trackable(state.tokens.get(token), eventType)) return Optional.empty();
        return mutate(s -> {
            PushTrackingToken value = s.tokens.get(token);
            if (!trackable(value, eventType)) return Optional.empty();
            boolean displayed = value.displayed() || "push_notification_displayed".equals(eventType);
            boolean clicked = value.clicked() || "push_notification_clicked".equals(eventType);
            s.tokens.put(token, new PushTrackingToken(value.token(), value.notificationId(),
                    value.subscriptionId(), value.bannerIds(), value.deliveryType(), value.expiresAt(),
                    displayed, clicked));
            PushSubscription subscription = s.subscriptions.get(value.subscriptionId());
            if (subscription == null || !subscription.analyticsEnabled()) return Optional.empty();
            return Optional.of(new TrackingContext(subscription.visitorId(), value));
        });
    }

    private static final Set<String> TRACK_EVENTS = Set.of("push_notification_displayed", "push_notification_clicked");

    private boolean trackable(PushTrackingToken value, String eventType) {
        // 모르는 이름이면 바뀌는 것이 없는데도 락과 파일 쓰기를 한다. 공개 경로라 막는다.
        if (!TRACK_EVENTS.contains(eventType)) return false;
        if (value == null || value.expiresAt().isBefore(clock.instant())) return false;
        if ("push_notification_displayed".equals(eventType) && value.displayed()) return false;
        return !("push_notification_clicked".equals(eventType) && value.clicked());
    }

    /**
     * 락 안에서 디스크를 다시 읽고, 고치고, 쓴다. 잠금이 정합성의 근거라 캐시를 믿지 않고 항상 다시 읽는다.
     * statePath가 없으면 메모리에서만 고친다.
     */
    private <R> R mutate(Function<State, R> change) {
        Path path = properties.statePath();
        if (path == null) return change.apply(state);
        try {
            return InterProcessFileLock.withOperationsWrite(() ->
                    InterProcessFileLock.withLock(path.resolveSibling(path.getFileName() + ".lock"),
                    lockTimeout, () -> {
                        state = load(state);
                        R result = change.apply(state);
                        prune(state);
                        save();
                        signature = signatureOf();
                        return result;
                    }));
        } catch (IOException e) {
            throw new UncheckedIOException("Push 상태 파일 저장 실패: " + path, e);
        }
    }

    /** 기록을 남겨 둘 기간. 토큰 만료(30일)와 같다. */
    static final Duration RETENTION = Duration.ofDays(30);

    /**
     * 쓸 때마다 지난 기록을 걷는다. 걷지 않으면 발송 한 번마다 구독 수만큼 토큰이 쌓이고, 모든 쓰기가 파일 전체를
     * 다시 읽고 쓰므로 파일과 처리 시간이 끝없이 커진다. 날짜 키(delivered "new_offer:날짜:구독", dailyOffers "날짜")는
     * 30일이 지나면 지운다. 그 밖의 delivered 키(옛 배너 발송 기록)는 더 늘지 않아 그대로 둔다.
     */
    private void prune(State s) {
        Instant now = clock.instant();
        String cutoff = now.minus(RETENTION).atZone(java.time.ZoneId.of("Asia/Seoul")).toLocalDate().toString();
        s.tokens.values().removeIf(t -> t.expiresAt().isBefore(now));
        if (s.delivered != null) s.delivered.removeIf(k -> {
            String[] parts = k.split(":", 3);
            return parts.length == 3 && "new_offer".equals(parts[0]) && parts[1].compareTo(cutoff) < 0;
        });
        if (s.dailyOffers != null) s.dailyOffers.keySet().removeIf(d -> d.compareTo(cutoff) < 0);
    }

    /** 파일이 지난번과 같으면(수정 시각, 크기, fileKey) 다시 읽지 않는다. 신규 오퍼 스케줄러가 1초마다 부른다. */
    private void refresh() {
        FileSignature now = signatureOf();
        if (now == null || now.equals(signature)) return;
        try {
            state = load(state);
        } catch (UncheckedIOException e) {
            // 읽기 전용 길이다. 메모리를 유지하고 signature를 갱신하지 않아 다음 호출이 다시 시도한다.
            return;
        }
        signature = now;
    }

    private FileSignature signatureOf() {
        Path path = properties.statePath();
        if (path == null) return null;
        try {
            BasicFileAttributes attrs = Files.readAttributes(path, BasicFileAttributes.class);
            return new FileSignature(attrs.lastModifiedTime(), attrs.size(), attrs.fileKey());
        } catch (IOException e) {
            return null;
        }
    }

    private record FileSignature(FileTime modified, long size, Object fileKey) {}

    /**
     * 디스크에서 읽는다. 파일이 없거나 해석할 수 없게 깨져 있으면 {@code fallback}(메모리의 마지막 정상 상태)을
     * 유지한다(깨진 파일은 옮긴다). 켜질 때부터 깨져 있으면 이을 메모리가 없으므로 읽기 실패로 다룬다. 읽기 자체가 실패하면(권한, I/O 오류) 파일을 그대로 두고
     * {@link UncheckedIOException}을 던진다. 읽기와 해석을 두 단계로 나눠 어느 단계의 예외인지로 가른다(#538).
     */
    private State load(State fallback) {
        if (properties.statePath() == null || !Files.exists(properties.statePath())) {
            memoryIsGood = true;
            return fallback;
        }
        String text;
        try {
            text = readText(properties.statePath());
        } catch (CharacterCodingException e) {
            // UTF-8이 아닌 바이트: 내용이 손상된 것이다.
            return recoverDamagedState(e, fallback);
        } catch (IOException e) {
            // 읽기 오류는 파일이 손상됐다는 뜻이 아니다. 옮기지 않고 둔다.
            // refresh가 1초마다 다시 읽으므로 연속 실패의 첫 건만 error와 스택으로 남기고 이후는 debug.
            if (!readFailing) {
                readFailing = true;
                log.error("Push 상태 파일을 읽지 못했다(파일은 그대로 둔다): path={}", properties.statePath(), e);
            } else {
                log.debug("Push 상태 파일 읽기 실패가 이어진다: path={}", properties.statePath(), e);
            }
            throw new UncheckedIOException("Push 상태 파일 읽기 실패: " + properties.statePath(), e);
        }
        try {
            State loaded = mapper.readValue(text, State.class);
            if (!valid(loaded)) throw new IOException("Push 상태 구조가 올바르지 않다");
            if (readFailing) log.info("Push 상태 파일 읽기가 되살아났다: path={}", properties.statePath());
            readFailing = false;
            memoryIsGood = true;
            return loaded;
        } catch (IOException e) {
            return recoverDamagedState(e, fallback);
        } catch (JacksonException e) {
            // Jackson 3부터 파싱 오류는 IOException이 아니다. 깨진 파일은 예전처럼 복구 길로 보낸다.
            return recoverDamagedState(new IOException(e), fallback);
        }
    }

    /** 시험에서 읽기 실패를 만들려고 패키지 범위로 둔다. */
    String readText(Path path) throws IOException {
        return Files.readString(path, StandardCharsets.UTF_8);
    }

    private boolean valid(State value) {
        return value != null
                && value.subscriptions != null
                && value.banners != null
                && value.tokens != null
                && value.delivered != null;
    }

    private State recoverDamagedState(IOException cause, State fallback) {
        if (!memoryIsGood) {
            // 켜질 때부터 깨져 있다. 옮기고 빈 메모리로 이으면 다음 쓰기가 "구독 0건"을 굳힌다. 사람이 고칠 때까지 파일을 두고 쓰기를 거절한다.
            if (!readFailing) {
                readFailing = true;
                log.error("켜질 때부터 Push 상태 파일이 손상돼 있다. 파일을 그대로 두고 푸시만 멈춘다. 백업에서 되돌리면 다시 읽는다: path={}",
                        properties.statePath(), cause);
            }
            throw new UncheckedIOException("Push 상태 파일 손상: " + properties.statePath(), cause);
        }
        readFailing = false;
        Path damaged = properties.statePath().resolveSibling(
                properties.statePath().getFileName() + ".corrupt-" + clock.instant().toEpochMilli());
        try {
            InterProcessFileLock.withOperationsWrite(() ->
                    Files.move(properties.statePath(), damaged, StandardCopyOption.REPLACE_EXISTING));
            log.error("손상된 Push 상태 파일을 격리하고 메모리 상태로 잇는다: backup={}", damaged, cause);
        } catch (IOException backupError) {
            log.error("Push 상태 파일을 읽거나 격리하지 못해 메모리 상태로 잇는다: path={}",
                    properties.statePath(), backupError);
        }
        return fallback;
    }

    /** 락 안에서만 부른다. {@code .tmp} 이름이 프로세스마다 겹치기 때문이다. */
    private void save() {
        if (properties.statePath() == null) return;
        try {
            if (properties.statePath().getParent() != null) Files.createDirectories(properties.statePath().getParent());
            var temp = properties.statePath().resolveSibling(properties.statePath().getFileName() + ".tmp");
            Files.writeString(temp, mapper.writeValueAsString(state), StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING);
            Files.move(temp, properties.statePath(), StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            throw new UncheckedIOException("Push 상태 파일 저장 실패: " + properties.statePath(), e);
        }
    }

    private static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static void require(String value, String name) {
        if (value == null || value.isBlank()) throw new IllegalArgumentException(name + "가 비어 있다");
    }

    public record TrackingContext(String visitorId, PushTrackingToken token) {}

    public static class State {
        public Map<String, PushSubscription> subscriptions = new LinkedHashMap<>();
        public Map<String, BannerNotificationState> banners = new LinkedHashMap<>();
        public Map<String, PushTrackingToken> tokens = new LinkedHashMap<>();
        public Set<String> delivered = new LinkedHashSet<>();
        public Map<String, DailyOfferNotification> dailyOffers = new LinkedHashMap<>();

        public State() {}
    }
}
