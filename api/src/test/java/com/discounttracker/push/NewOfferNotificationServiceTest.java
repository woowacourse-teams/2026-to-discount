package com.discounttracker.push;

import com.discounttracker.comparison.BrandComparison;
import com.discounttracker.comparison.BrandComparisonService;
import com.discounttracker.offer.AmountKind;
import com.discounttracker.offer.Certainty;
import com.discounttracker.offer.Offer;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class NewOfferNotificationServiceTest {
    @TempDir Path temp;
    private final Clock clock = Clock.fixed(Instant.parse("2026-10-08T02:15:00Z"), ZoneId.of("Asia/Seoul"));
    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void selectsLargestNewBestAndExcludesOldSoldOutAndUncertainOffers() {
        Offer old = offer(20000, "2026-10-07T02:00:00Z");
        Offer lowerNew = offer(8000, "2026-10-08T01:00:00Z");
        Offer soldOut = offer(30000, "2026-10-08T01:00:00Z");
        when(soldOut.soldOut()).thenReturn(true);
        Offer random = offer(50000, "2026-10-08T01:00:00Z");
        when(random.certainty()).thenReturn(Certainty.RANDOM);
        var targets = NewOfferNotificationService.candidates(List.of(
                brand("낮은신규", old, lowerNew), brand("BHC", lowerNew),
                brand("최고", offer(10000, "2026-10-07T15:00:00Z")),
                brand("제외", soldOut, random)));
        assertThat(targets).extracting(DailyOfferNotification.Target::brand).containsExactly("최고", "BHC");
    }

    @Test
    void onlyOffersJudgedNewAreCandidates() {
        Offer newOne = offer("coupangeats", 10000, true);
        Offer old = offer("coupangeats", 9000, false);
        Offer unknown = offer("baemin", 12000, null);
        var targets = NewOfferNotificationService.candidates(
                List.of(brand("청년피자", newOne, old), brand("BBQ", unknown)));
        assertThat(targets).extracting(DailyOfferNotification.Target::brand).containsExactly("청년피자");
    }

    @Test
    void persistsRandomScheduleInsideRemainingWindow() {
        var store = store();
        var comparisons = mock(BrandComparisonService.class);
        var service = service(store, mock(WebPushSender.class), comparisons);
        service.sendDueOffer();
        var planned = store.dailyOffer("2026-10-08", 0);
        assertThat(planned.scheduledEpochSecond()).isBetween(clock.instant().getEpochSecond(),
                Instant.parse("2026-10-08T02:30:00Z").getEpochSecond());
        assertThat(store().dailyOffer("2026-10-08", 0)).isEqualTo(planned);
    }

    @Test
    void retriesOnlyFailedSubscriptionAfterRestartAndKeepsSelectedOffer() throws Exception {
        var store = store();
        store.dailyOffer("2026-10-08", clock.instant().getEpochSecond());
        store.upsert("https://fcm.googleapis.com/fcm/send/one", "key", "auth", "one", true);
        store.upsert("https://fcm.googleapis.com/fcm/send/two", "key", "auth", "two", true);
        var comparisons = mock(BrandComparisonService.class);
        var bhc = brand("BHC", offer(8000, "2026-10-08T01:00:00Z"));
        when(comparisons.compare()).thenReturn(List.of(bhc));
        var sender = mock(WebPushSender.class);
        when(sender.send(any(), any())).thenReturn(201, 500);
        service(store, sender, comparisons).sendDueOffer();
        assertThat(store.dailyOffer("2026-10-08", 0).complete()).isFalse();
        assertThatThrownBy(() -> service(store, sender, comparisons).update(LocalDate.parse("2026-10-08"), "exclude", null))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);

        var restored = store();
        var retrySender = mock(WebPushSender.class);
        when(retrySender.send(any(), any())).thenReturn(201);
        var larger = brand("더큰할인", offer(15000, "2026-10-08T02:16:00Z"));
        when(comparisons.compare()).thenReturn(List.of(bhc, larger));
        var resumed = service(restored, retrySender, comparisons);
        resumed.sendDueOffer();
        resumed.sendDueOffer();
        var payload = org.mockito.ArgumentCaptor.forClass(String.class);
        verify(retrySender, times(1)).send(any(), payload.capture());
        assertThat(mapper.readTree(payload.getValue()).get("title").asString()).isEqualTo("BHC 8,000원 할인");
        assertThat(restored.dailyOffer("2026-10-08", 0).complete()).isTrue();
    }

    @Test
    void doesNotSendBeforeScheduleOrAfterWindowAndSkipsEmptyDay() {
        var store = store();
        store.dailyOffer("2026-10-08", clock.instant().plusSeconds(100).getEpochSecond());
        var sender = mock(WebPushSender.class);
        var comparisons = mock(BrandComparisonService.class);
        service(store, sender, comparisons).sendDueOffer();
        verifyNoInteractions(sender, comparisons);
        Clock late = Clock.fixed(Instant.parse("2026-10-08T02:31:00Z"), clock.getZone());
        new NewOfferNotificationService(properties(), store, sender, new PushMessageFactory(mapper), comparisons, late).sendDueOffer();
        verifyNoInteractions(sender, comparisons);

        store.saveDailyOffer("2026-10-08", new DailyOfferNotification(clock.instant().getEpochSecond(), null, false));
        when(comparisons.compare()).thenReturn(List.of());
        service(store, sender, comparisons).sendDueOffer();
        assertThat(store.dailyOffer("2026-10-08", 0).complete()).isTrue();
        verifyNoInteractions(sender);
    }

    @Test
    void manualReplacementPersistsAndIsUsedByActualSend() throws Exception {
        var store = store();
        store.dailyOffer("2026-10-08", clock.instant().getEpochSecond());
        store.upsert("https://fcm.googleapis.com/fcm/send/one", "key", "auth", "one", true);
        var comparisons = mock(BrandComparisonService.class);
        var high = brand("최고", offer(12000, "2026-10-08T01:00:00Z"));
        var low = brand("BHC", offer(8000, "2026-10-08T01:00:00Z"));
        when(comparisons.compare()).thenReturn(List.of(high, low));
        var sender = mock(WebPushSender.class);
        when(sender.send(any(), any())).thenReturn(201);
        var service = service(store, sender, comparisons);
        var preview = service.next(null);
        assertThat(preview.selected().offer().brand()).isEqualTo("최고");
        String id = preview.candidates().stream().filter(value -> value.offer().brand().equals("BHC")).findFirst().orElseThrow().offerId();
        var selected = service.update(null, "replace", id);
        assertThat(selected.mode()).isEqualTo("replace");
        assertThat(selected.selected().offer().brand()).isEqualTo("BHC");
        var restored = store();
        assertThat(restored.dailyOffer("2026-10-08", 0).overridden()).isTrue();
        service(restored, sender, comparisons).sendDueOffer();
        var payload = org.mockito.ArgumentCaptor.forClass(String.class);
        verify(sender).send(any(), payload.capture());
        assertThat(mapper.readTree(payload.getValue()).get("title").asString()).isEqualTo("BHC 8,000원 할인");
    }

    @Test
    void exclusionIsPersistentAndCanBeRestoredToAutoBeforeSending() {
        var store = store();
        store.dailyOffer("2026-10-08", clock.instant().getEpochSecond());
        var comparisons = mock(BrandComparisonService.class);
        var bhc = brand("BHC", offer(8000, "2026-10-08T01:00:00Z"));
        when(comparisons.compare()).thenReturn(List.of(bhc));
        var sender = mock(WebPushSender.class);
        var service = service(store, sender, comparisons);
        var excluded = service.update(null, "exclude", null);
        assertThat(excluded.selected()).isNull();
        assertThat(excluded.automatic().offer().brand()).isEqualTo("BHC");
        var restored = store();
        service(restored, sender, comparisons).sendDueOffer();
        verifyNoInteractions(sender);
        assertThat(restored.dailyOffer("2026-10-08", 0).excluded()).isTrue();
        var reset = service(restored, sender, comparisons).update(null, "auto", null);
        assertThat(reset.mode()).isEqualTo("auto");
        assertThat(reset.selected().offer().brand()).isEqualTo("BHC");
        assertThat(reset.scheduledAt()).isEqualTo(excluded.scheduledAt());
    }

    @Test
    void rejectsInvalidReplacementAndPastDateWithoutOverwritingSelection() {
        var comparisons = mock(BrandComparisonService.class);
        when(comparisons.compare()).thenReturn(List.of());
        var store = store();
        var service = service(store, mock(WebPushSender.class), comparisons);
        assertThatThrownBy(() -> service.update(null, "replace", "not-an-offer"))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        assertThat(store.dailyOffer("2026-10-08", 0).overridden()).isFalse();
        assertThatThrownBy(() -> service.next(LocalDate.parse("2026-10-07")))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
    }

    @Test
    void payloadUsesApprovedCopyAndFirstComeBenefit() throws Exception {
        var target = new DailyOfferNotification.Target("홍콩반점0410", "baemin", 8000, true, "2026-10-08T01:00:00Z");
        var payload = mapper.readTree(new PushMessageFactory(mapper).offerPayload(target, "display", "click", "id"));
        assertThat(payload.get("title").asString()).isEqualTo("홍콩반점0410 8,000원 선착순 할인");
        assertThat(payload.get("body").asString()).isEqualTo("할인 시간과 적용 조건을 확인해 보세요.");
        assertThat(payload.get("url").asString()).isEqualTo("click");
    }

    /** 켜 두면 읽기를 failuresLeft번 실패시킨다(0이 되면 정상). alwaysFail이면 계속 실패한다. */
    private static class FlakyStore extends PushStateStore {
        int failuresLeft;
        boolean alwaysFail;
        FlakyStore(PushProperties properties, ObjectMapper mapper, Clock clock) { super(properties, mapper, clock); }
        @Override
        String readText(Path path) throws java.io.IOException {
            if (alwaysFail || failuresLeft-- > 0) throw new java.io.IOException("읽기 오류(시험)");
            return super.readText(path);
        }
    }

    private static final String DATE = "2026-10-08";

    /** 오늘 칸과 대상이 이미 저장돼 있고, 메모리는 구독 0건인데 디스크(다른 프로세스가 쓴 것)에는 1건이 있는 상태. */
    private FlakyStore storeWithTargetAndDiskSubscription(BrandComparisonService comparisons) {
        var bhc = brand("BHC", offer(8000, "2026-10-08T01:00:00Z"));
        when(comparisons.compare()).thenReturn(List.of(bhc));
        var flaky = new FlakyStore(properties(), mapper, clock);
        flaky.dailyOffer(DATE, clock.instant().getEpochSecond());
        flaky.saveDailyOffer(DATE, new DailyOfferNotification(clock.instant().getEpochSecond(),
                NewOfferNotificationService.candidates(List.of(bhc)).get(0), false));
        store().upsert("https://fcm.googleapis.com/fcm/send/one", "key", "auth", "one", true);
        assertThat(store().activeSubscriptions()).hasSize(1);
        return flaky;
    }

    @Test
    void doesNotCompleteDayWhenSubscriptionReadFailsButLaterSaveReadSucceeds() {
        var comparisons = mock(BrandComparisonService.class);
        var flaky = storeWithTargetAndDiskSubscription(comparisons);
        var sender = mock(WebPushSender.class);
        flaky.failuresLeft = 2; // plan의 refresh, 구독 조회의 refresh는 실패하고 저장의 읽기는 성공
        service(flaky, sender, comparisons).sendDueOffer();
        assertThat(store().dailyOffer(DATE, 0).complete()).isFalse();
        verifyNoInteractions(sender);
    }

    @Test
    void staysUncompleteWhileUnreadableThenSendsOnceReadRecoversInsideWindow() {
        var comparisons = mock(BrandComparisonService.class);
        var flaky = storeWithTargetAndDiskSubscription(comparisons);
        var sender = mock(WebPushSender.class);
        when(sender.send(any(), any())).thenReturn(201);
        var service = service(flaky, sender, comparisons);
        flaky.alwaysFail = true;
        for (int i = 0; i < 3; i++) service.sendDueOffer();
        assertThat(store().dailyOffer(DATE, 0).complete()).isFalse();
        verifyNoInteractions(sender);

        flaky.alwaysFail = false;
        service.sendDueOffer();
        verify(sender, times(1)).send(any(), any());
        assertThat(store().dailyOffer(DATE, 0).complete()).isTrue();
    }

    /** 켜질 때부터 파일이 깨져 있으면 예약도 못 적는다. 1초마다 예외를 던지지 말고 경고 한 번으로 미룬다. */
    @Test
    void postponesInsteadOfThrowingWhenStateIsDamagedAtStartup() throws Exception {
        java.nio.file.Files.writeString(properties().statePath(), "{ 깨진 json");
        var sender = mock(WebPushSender.class);

        service(store(), sender, mock(BrandComparisonService.class)).sendDueOffer();

        verifyNoInteractions(sender);
        assertThat(java.nio.file.Files.readString(properties().statePath())).isEqualTo("{ 깨진 json");
    }

    @Test
    void completesDayWhenReadSucceedsAndThereAreReallyNoSubscriptions() {
        var comparisons = mock(BrandComparisonService.class);
        var bhc = brand("BHC", offer(8000, "2026-10-08T01:00:00Z"));
        when(comparisons.compare()).thenReturn(List.of(bhc));
        var store = store();
        store.saveDailyOffer(DATE, new DailyOfferNotification(clock.instant().getEpochSecond(),
                NewOfferNotificationService.candidates(List.of(bhc)).get(0), false));
        var sender = mock(WebPushSender.class);
        service(store, sender, comparisons).sendDueOffer();
        assertThat(store.dailyOffer(DATE, 0).complete()).isTrue();
        verifyNoInteractions(sender);
    }

    @Test
    void logsNotSentOnceWhenUnreadableUntilWindowEnds() {
        var comparisons = mock(BrandComparisonService.class);
        var flaky = storeWithTargetAndDiskSubscription(comparisons);
        var sender = mock(WebPushSender.class);
        var now = new java.util.concurrent.atomic.AtomicReference<>(clock.instant());
        Clock moving = new Clock() {
            @Override public ZoneId getZone() { return clock.getZone(); }
            @Override public Clock withZone(ZoneId zone) { return this; }
            @Override public Instant instant() { return now.get(); }
        };
        var service = new NewOfferNotificationService(properties(), flaky, sender,
                new PushMessageFactory(mapper), comparisons, moving);
        var appender = new ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent>();
        appender.start();
        var logger = (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(NewOfferNotificationService.class);
        logger.addAppender(appender);
        try {
            flaky.alwaysFail = true;
            service.sendDueOffer();
            service.sendDueOffer();
            now.set(Instant.parse("2026-10-08T02:31:00Z"));
            service.sendDueOffer();
            service.sendDueOffer();
        } finally {
            logger.detachAppender(appender);
        }
        assertThat(appender.list).filteredOn(e -> e.getFormattedMessage().contains("판정 보류")).hasSize(1);
        assertThat(appender.list).filteredOn(e -> e.getFormattedMessage().contains("미발송")
                && e.getLevel() == ch.qos.logback.classic.Level.ERROR).hasSize(1);
        verifyNoInteractions(sender);
        assertThat(store().dailyOffer(DATE, 0).complete()).isFalse();
    }

    /** 쓰기 한 번마다 디스크를 다시 읽으므로 읽은 횟수로 쓴 횟수를 센다. */
    private static class CountingStore extends PushStateStore {
        int reads;
        CountingStore(PushProperties properties, ObjectMapper mapper, Clock clock) { super(properties, mapper, clock); }
        @Override
        String readText(Path path) throws java.io.IOException {
            reads++;
            return super.readText(path);
        }
    }

    private void seedSubscriptions(int count) throws Exception {
        var one = store().upsert("https://fcm.googleapis.com/fcm/send/seed", "key", "auth", "seed", true);
        var root = (tools.jackson.databind.node.ObjectNode) mapper.readTree(java.nio.file.Files.readString(properties().statePath()));
        var subscriptions = (tools.jackson.databind.node.ObjectNode) root.get("subscriptions");
        var template = (tools.jackson.databind.node.ObjectNode) subscriptions.get(one.id());
        subscriptions.removeAll();
        for (int i = 0; i < count; i++) {
            subscriptions.set("s" + i, template.deepCopy().put("id", "s" + i).put("endpoint", "https://fcm.googleapis.com/fcm/send/" + i));
        }
        java.nio.file.Files.writeString(properties().statePath(), mapper.writeValueAsString(root));
    }

    private BrandComparisonService oneOffer() {
        var comparisons = mock(BrandComparisonService.class);
        var bhc = brand("BHC", offer(8000, "2026-10-08T01:00:00Z"));
        when(comparisons.compare()).thenReturn(List.of(bhc));
        return comparisons;
    }

    @Test
    void writesStateInBatchesNotTwicePerSubscription() throws Exception {
        seedSubscriptions(2000);
        store().dailyOffer(DATE, clock.instant().getEpochSecond());
        var counting = new CountingStore(properties(), mapper, clock);
        var sender = mock(WebPushSender.class, withSettings().stubOnly());
        when(sender.send(any(), any())).thenReturn(201);
        service(counting, sender, oneOffer()).sendDueOffer();
        assertThat(counting.reads).isLessThan(60);
        var after = store();
        assertThat(after.dailyOffer(DATE, 0).complete()).isTrue();
        assertThat(java.util.stream.IntStream.range(0, 2000).allMatch(i -> after.wasDelivered("new_offer:" + DATE + ":s" + i))).isTrue();
    }

    @Test
    void resumesAfterCrashWithoutMissingAnyoneAndRepeatsAtMostOneBatch() throws Exception {
        seedSubscriptions(180);
        store().dailyOffer(DATE, clock.instant().getEpochSecond());
        var sent = new java.util.ArrayList<String>();
        var sender = mock(WebPushSender.class);
        when(sender.send(any(), any())).thenAnswer(call -> {
            if (sent.size() == 120) throw new OutOfMemoryError("서버가 죽음(시험)");
            sent.add(((PushSubscription) call.getArgument(0)).id());
            return 201;
        });
        assertThatThrownBy(() -> service(store(), sender, oneOffer()).sendDueOffer()).isInstanceOf(OutOfMemoryError.class);

        var resumedSender = mock(WebPushSender.class);
        when(resumedSender.send(any(), any())).thenAnswer(call -> {
            sent.add(((PushSubscription) call.getArgument(0)).id());
            return 201;
        });
        service(store(), resumedSender, oneOffer()).sendDueOffer();
        assertThat(new java.util.HashSet<>(sent)).hasSize(180);
        assertThat(sent.size() - 180).isBetween(1, NewOfferNotificationService.RECORD_EVERY);
        assertThat(store().dailyOffer(DATE, 0).complete()).isTrue();
    }

    @Test
    void turnsOffGoneSubscriptionsButKeepsOneRegisteredAgainMeanwhile() throws Exception {
        seedSubscriptions(3);
        var store = store();
        var before = store.activeSubscriptions();
        var again = before.get(1);
        var renewed = new PushSubscription(again.id(), again.endpoint(), again.p256dh(), again.auth(), again.visitorId(),
                again.analyticsEnabled(), again.createdAt(), again.updatedAt().minusSeconds(5), true);
        store.recordDeliveries(List.of("new_offer:" + DATE + ":s2"), List.of(before.get(0), renewed));
        assertThat(store().activeSubscriptions()).extracting(PushSubscription::id).containsExactly("s1", "s2");
        assertThat(store().wasDelivered("new_offer:" + DATE + ":s2")).isTrue();
    }

    private PushProperties properties() {
        return new PushProperties(true, "public", "private", "mailto:test@example.com", temp.resolve("state.json"), "https://front.example/", "https://api.example");
    }
    private PushStateStore store() { return new PushStateStore(properties(), mapper, clock); }
    private NewOfferNotificationService service(PushStateStore store, WebPushSender sender, BrandComparisonService comparisons) {
        return new NewOfferNotificationService(properties(), store, sender, new PushMessageFactory(mapper), comparisons, clock);
    }
    private static BrandComparison brand(String name, Offer... offers) {
        var brand = mock(BrandComparison.class);
        when(brand.name()).thenReturn(name);
        when(brand.offers()).thenReturn(List.of(offers));
        return brand;
    }
    private static Offer offer(int amount, String firstSeenAt) {
        var offer = mock(Offer.class);
        when(offer.amount()).thenReturn(amount);
        when(offer.platform()).thenReturn("coupangeats");
        when(offer.certainty()).thenReturn(Certainty.EXACT);
        when(offer.kind()).thenReturn(AmountKind.DISCOUNT);
        when(offer.firstSeenAt()).thenReturn(firstSeenAt);
        // 신규 판정은 이제 이력(isNew)이 한다. 기존 기대를 지키려고 시계 날(2026-10-08 KST)에 처음 본 것을 신규로 둔다.
        when(offer.isNew()).thenReturn(Instant.parse(firstSeenAt).atZone(ZoneId.of("Asia/Seoul")).toLocalDate()
                .equals(LocalDate.parse("2026-10-08")));
        return offer;
    }
    private static Offer offer(String platform, int amount, Boolean isNew) {
        var offer = offer(amount, "2026-10-01T00:00:00Z");
        when(offer.platform()).thenReturn(platform);
        when(offer.isNew()).thenReturn(isNew);
        return offer;
    }
}
