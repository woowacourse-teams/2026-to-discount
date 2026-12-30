package com.discounttracker.web;

import com.discounttracker.analytics.AnalyticsEventService;
import com.discounttracker.analytics.ClientFingerprint;
import com.discounttracker.banner.BannerCatalog;
import com.discounttracker.comparison.BrandComparisonService;
import com.discounttracker.push.BannerNotificationService;
import com.discounttracker.push.NewOfferNotificationService;
import com.discounttracker.push.PushMessageFactory;
import com.discounttracker.push.PushProperties;
import com.discounttracker.push.PushStateStore;
import com.discounttracker.push.WebPushSender;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockHttpServletRequest;
import tools.jackson.databind.ObjectMapper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * #192 설계 표를 박는다. 임시 인스턴스(enabled=false, statePath 설정)에서 어떤 진입점이 상태 파일을 쓰는가.
 * 누가 configured() 확인을 더하거나 빼면 여기가 틀어진다.
 */
class PushStateWriteEntryPointTest {
    @TempDir Path temp;

    Path file;
    Clock clock = Clock.fixed(Instant.parse("2026-09-21T02:00:00Z"), ZoneId.of("Asia/Seoul"));
    PushProperties disabled;
    PushStateStore store;

    @BeforeEach
    void setUp() {
        file = temp.resolve("push.json");
        disabled = new PushProperties(false, "public", "private", "mailto:t@example.com", file,
                "https://front.example/", "https://api.example");
        store = new PushStateStore(disabled, new ObjectMapper(), clock);
    }

    @Test
    void unsubscribeTrackAndObserveWriteEvenWhenDisabled() throws Exception {
        var subscription = store.upsert("https://fcm.googleapis.com/x", "k", "a", "v", true);
        var token = store.createToken("n", subscription.id(), List.of("b"), "digest");

        Files.delete(file);
        new PushSubscriptionController(disabled, store, new ClientFingerprint())
                .unsubscribe(new PushSubscriptionController.UnsubscribeRequest("https://fcm.googleapis.com/x"));
        assertThat(file).exists();

        Files.delete(file);
        new PushTrackingController(store, mock(AnalyticsEventService.class), disabled, clock)
                .displayed(token.token());
        assertThat(file).exists();

        Files.delete(file);
        new BannerNotificationService(store).onReload(List.of());
        assertThat(file).exists();
    }

    /** 켜질 때부터 상태 파일이 깨져 있으면 푸시만 멈춘다. 할인과 배너 반영은 이 때문에 실패하지 않는다. */
    @Test
    void damagedStateAtStartupStopsOnlyPush() throws Exception {
        Files.writeString(file, "{ 깨진 json");
        var enabled = new PushProperties(true, "public", "private", "mailto:t@example.com", file,
                "https://front.example/", "https://api.example");
        store = new PushStateStore(enabled, new ObjectMapper(), clock);
        var controller = new PushSubscriptionController(enabled, store, new ClientFingerprint());
        var request = new PushSubscriptionController.SubscriptionRequest(
                "https://fcm.googleapis.com/x", new PushSubscriptionController.Keys("k", "a"), "v", true);

        assertThat(new BannerNotificationService(store).onReload(List.of()).activated()).isZero();
        assertThat(controller.subscribe(request, new MockHttpServletRequest()).getStatusCode().value()).isEqualTo(503);
        assertThat(controller.unsubscribe(new PushSubscriptionController.UnsubscribeRequest("https://fcm.googleapis.com/x"))
                .getStatusCode().value()).isEqualTo(503);
        assertThat(Files.readString(file)).isEqualTo("{ 깨진 json");
    }

    @Test
    void subscribeAndSchedulerDoNotWriteWhenDisabled() {
        var request = new PushSubscriptionController.SubscriptionRequest(
                "https://fcm.googleapis.com/x", new PushSubscriptionController.Keys("k", "a"), "v", true);
        var response = new PushSubscriptionController(disabled, store, new ClientFingerprint())
                .subscribe(request, new MockHttpServletRequest());
        assertThat(response.getStatusCode().value()).isEqualTo(503);

        new NewOfferNotificationService(disabled, store, mock(WebPushSender.class),
                mock(PushMessageFactory.class), mock(BrandComparisonService.class), clock).sendDueOffer();

        assertThat(file).doesNotExist();
    }

    @Test
    void subscribeIsRateLimitedPerClient() {
        var enabled = new PushProperties(true, "public", "private", "mailto:t@example.com", file,
                "https://front.example/", "https://api.example");
        var controller = new PushSubscriptionController(enabled, store, new ClientFingerprint());
        var request = new PushSubscriptionController.SubscriptionRequest(
                "https://fcm.googleapis.com/x", new PushSubscriptionController.Keys("k", "a"), "v", true);
        var http = new MockHttpServletRequest();
        http.addHeader("X-Real-IP", "203.0.113.9");
        int last = 0;
        for (int i = 0; i < 11; i++) last = controller.subscribe(request, http).getStatusCode().value();
        assertThat(last).isEqualTo(429);

        var other = new MockHttpServletRequest();
        other.addHeader("X-Real-IP", "203.0.113.10");
        assertThat(controller.subscribe(request, other).getStatusCode().value()).isEqualTo(200);
    }
}
