package com.discounttracker.web;

import com.discounttracker.analytics.ClientFingerprint;
import com.discounttracker.analytics.EventRateLimiter;
import com.discounttracker.push.PushProperties;
import com.discounttracker.push.PushEndpointPolicy;
import com.discounttracker.push.PushStateStore;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.UncheckedIOException;
import java.util.Map;

@RestController
@RequestMapping("/api/push")
public class PushSubscriptionController {
    private final PushProperties properties;
    private final PushStateStore store;
    private final ClientFingerprint fingerprint;
    /** 공개 등록 경로가 파일을 무한히 키우지 못하게 IP별로 분당 10건만 받는다. */
    private final EventRateLimiter limiter = new EventRateLimiter();

    public PushSubscriptionController(PushProperties properties, PushStateStore store, ClientFingerprint fingerprint) {
        this.properties = properties;
        this.store = store;
        this.fingerprint = fingerprint;
    }

    @GetMapping("/public-key")
    public ResponseEntity<?> publicKey() {
        if (!properties.configured()) return ResponseEntity.notFound().build();
        return ResponseEntity.ok(Map.of("publicKey", properties.publicKey()));
    }

    @PostMapping("/subscriptions")
    public ResponseEntity<?> subscribe(@RequestBody SubscriptionRequest request, HttpServletRequest http) {
        if (!properties.configured()) return ResponseEntity.status(503).body(Map.of("enabled", false));
        if (!limiter.tryConsume(fingerprint.hashForLimit(http), 12)) return ResponseEntity.status(429).body(Map.of("error", "rate_limited"));
        if (request == null || request.keys() == null) {
            return ResponseEntity.badRequest().body(Map.of("error", "invalid_subscription"));
        }
        if (!PushEndpointPolicy.isAllowed(request.endpoint())) {
            return ResponseEntity.badRequest().body(Map.of("error", "invalid_subscription"));
        }
        try {
            var saved = store.upsert(request.endpoint(), request.keys().p256dh(), request.keys().auth(),
                    request.visitorId(), request.analyticsEnabled());
            return ResponseEntity.ok(Map.of("subscriptionId", saved.id()));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", "invalid_subscription"));
        } catch (UncheckedIOException e) {
            return unavailable();
        }
    }

    /** 상태 파일을 못 읽거나 못 쓴다. 원인은 저장소가 로그로 남긴다. */
    private static ResponseEntity<?> unavailable() {
        return ResponseEntity.status(503).body(Map.of("error", "push_unavailable"));
    }

    @DeleteMapping("/subscriptions")
    public ResponseEntity<?> unsubscribe(@RequestBody UnsubscribeRequest request) {
        if (request == null || request.endpoint() == null || request.endpoint().isBlank()) {
            return ResponseEntity.badRequest().body(Map.of("error", "invalid_subscription"));
        }
        try {
            store.remove(request.endpoint());
        } catch (UncheckedIOException e) {
            return unavailable();
        }
        return ResponseEntity.noContent().build();
    }

    public record SubscriptionRequest(String endpoint, Keys keys, String visitorId,
                                      boolean analyticsEnabled) {}
    public record Keys(String p256dh, String auth) {}
    public record UnsubscribeRequest(String endpoint) {}
}
