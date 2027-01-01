package com.discounttracker.web;

import com.discounttracker.analytics.ClientFingerprint;
import com.discounttracker.push.PushProperties;
import com.discounttracker.push.PushStateStore;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 푸시 구독 등록과 해지를 웹이 보내는 JSON 그대로 HTTP로 부른다(#624).
 * 컨트롤러 메서드를 직접 부르는 시험은 JSON 필드 이름이 어긋나도 초록이었다.
 * 스케줄러가 없는 슬라이스라 등록한 가짜 구독으로 발송을 시도하지 않는다.
 */
@WebMvcTest(PushSubscriptionController.class)
@Import({PushProperties.class, PushStateStore.class, ClientFingerprint.class})
class PushSubscriptionHttpTest {
    private static final String ENDPOINT = "https://fcm.googleapis.com/fcm/send/624-endpoint";
    private static final Path STATE = tempState();

    @DynamicPropertySource
    static void pushProperties(DynamicPropertyRegistry registry) {
        registry.add("discount.push.enabled", () -> "true");
        registry.add("discount.push.public-key", () -> "public");
        registry.add("discount.push.private-key", () -> "private");
        registry.add("discount.push.state-path", STATE::toString);
    }

    private static Path tempState() {
        try {
            return Files.createTempDirectory("push-http-test").resolve("push.json");
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @Autowired MockMvc mvc;
    @Autowired PushStateStore store;

    // 출처: web/src/pushNotifications.js subscriptionBody. keys는 PushSubscription.toJSON() 값 그대로다.
    private static String webBody(String endpoint) {
        return """
                {"endpoint":"%s","keys":{"p256dh":"key-p256dh","auth":"key-auth"},
                 "visitorId":"v_624","analyticsEnabled":true}
                """.formatted(endpoint);
    }

    // 출처: web/src/pushNotifications.js 해지 몸.
    private static String unsubscribeBody(String endpoint) {
        return "{\"endpoint\":\"" + endpoint + "\"}";
    }

    @Test
    void subscribeStoresEveryFieldTheWebSends() throws Exception {
        String endpoint = ENDPOINT + "/all-fields";
        mvc.perform(post("/api/push/subscriptions").contentType(MediaType.APPLICATION_JSON)
                        .content(webBody(endpoint)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.subscriptionId").exists());

        var saved = store.activeSubscriptions().stream()
                .filter(s -> endpoint.equals(s.endpoint())).findFirst().orElseThrow();
        assertThat(saved.p256dh()).isEqualTo("key-p256dh");
        assertThat(saved.auth()).isEqualTo("key-auth");
        // 어긋나면 조용히 null, false로 저장되는 칸이다. 기본값과 다른 값으로 보냈다.
        assertThat(saved.visitorId()).isEqualTo("v_624");
        assertThat(saved.analyticsEnabled()).isTrue();
    }

    @Test
    void unsubscribeRemovesTheSubscription() throws Exception {
        String endpoint = ENDPOINT + "/to-remove";
        mvc.perform(post("/api/push/subscriptions").contentType(MediaType.APPLICATION_JSON)
                        .content(webBody(endpoint)))
                .andExpect(status().isOk());
        assertThat(store.activeSubscriptions()).anyMatch(s -> endpoint.equals(s.endpoint()));

        mvc.perform(delete("/api/push/subscriptions").contentType(MediaType.APPLICATION_JSON)
                        .content(unsubscribeBody(endpoint)))
                .andExpect(status().isNoContent());

        assertThat(store.activeSubscriptions()).noneMatch(s -> endpoint.equals(s.endpoint()));
    }

    @Test
    void subscribeWithoutKeysIsRejectedAndStoresNothing() throws Exception {
        int before = store.activeSubscriptions().size();
        mvc.perform(post("/api/push/subscriptions").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"endpoint\":\"" + ENDPOINT + "/no-keys\",\"visitorId\":\"v_624\","
                                + "\"analyticsEnabled\":true}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("invalid_subscription"));
        assertThat(store.activeSubscriptions()).hasSize(before);
    }
}
