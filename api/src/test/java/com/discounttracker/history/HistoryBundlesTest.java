package com.discounttracker.history;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.ByteArrayResource;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class HistoryBundlesTest {

    private static final String ONE = """
            {"days":[{"date":"2026-10-08","platform":"coupangeats","brand":"청년피자","state":"published","max":10000}],
             "coverage":[{"date":"2026-10-08","platforms":["coupangeats"]}]}
            """;
    private static final String TWO = """
            {"days":[{"date":"2026-10-08","platform":"coupangeats","brand":"청년피자","state":"published","max":10000},
                     {"date":"2026-10-08","platform":"baemin","brand":"청년분식","state":"published","max":5000}],
             "coverage":[{"date":"2026-10-08","platforms":["coupangeats","baemin"]}]}
            """;

    /** 읽을 때마다 body를 내준다. reload() 때 새 OfferHistory가 만들어진다. */
    private static final class Swappable extends ByteArrayResource {
        volatile String body;
        Swappable(String body) { super(new byte[0]); this.body = body; }
        @Override public InputStream getInputStream() throws IOException {
            return new ByteArrayInputStream(body.getBytes(StandardCharsets.UTF_8));
        }
    }

    private static final class MutableClock extends Clock {
        volatile Instant now = Instant.parse("2026-10-09T03:00:00Z");
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }
    }

    private final Swappable file = new Swappable(ONE);
    private final HistoryRepository repo = new HistoryRepository(file);
    private final MutableClock clock = new MutableClock();
    private final AtomicInteger calls = new AtomicInteger();
    private final HistoryBundles bundles = new HistoryBundles(repo, clock, (h, b, r, t) -> {
        calls.incrementAndGet();
        return HistoryResponse.of(h, b, r, t);
    });

    @Test
    void sameHistoryAndDayComputesOnce() {
        var a = bundles.get("1m");
        var b = bundles.get("1m");
        assertSame(a, b);
        assertEquals(1, calls.get()); // 브랜드 1개
    }

    @Test
    void eachRangeComputesOnce() {
        bundles.get("1m");
        bundles.get("3m");
        bundles.get("all");
        bundles.get("3m");
        assertEquals(3, calls.get());
    }

    @Test
    void reloadGivesNewValue() {
        assertEquals(List.of("청년피자"), List.copyOf(bundles.get("1m").keySet()));
        file.body = TWO;
        assertTrue(repo.reload());
        assertEquals(List.of("청년분식", "청년피자"), List.copyOf(bundles.get("1m").keySet()));
    }

    /** 1m 시작일 바로 그날(09-09)에 점이 있다. 하루가 지나면 묶음에서 그 점이 빠져야 한다. */
    private static final String EDGE = """
            {"days":[{"date":"2026-09-09","platform":"coupangeats","brand":"청년피자","state":"published","max":7000},
                     {"date":"2026-10-08","platform":"coupangeats","brand":"청년피자","state":"published","max":10000}],
             "coverage":[{"date":"2026-09-09","platforms":["coupangeats"]},{"date":"2026-10-08","platforms":["coupangeats"]}]}
            """;

    @Test
    void nextDayComputesAgainAndShiftsStart() {
        file.body = EDGE;
        assertTrue(repo.reload());
        var before = bundles.get("1m").get("청년피자");
        assertEquals(LocalDate.parse("2026-09-09"), before.best().get(0).date());
        clock.now = clock.now.plusSeconds(86400);
        var after = bundles.get("1m").get("청년피자");
        assertEquals(2, calls.get());
        // 묶음이 낸 값 자체로 본다: 시작일 09-09가 빠지고 새 today로 계산한 값과 같다
        assertEquals(LocalDate.parse("2026-10-08"), after.best().get(0).date());
        assertEquals(HistoryResponse.of(repo.current(), "청년피자", "1m", LocalDate.parse("2026-10-10")), after);
    }

    /** 저장한 응답은 요청끼리 나눠 쓴다. 안쪽 목록과 맵을 고칠 수 없어야 한다. */
    @Test
    void sharedResponseCannotBeModified() {
        var r = bundles.get("1m").get("청년피자");
        assertFalse(r.best().isEmpty());
        assertThrows(UnsupportedOperationException.class, () -> r.best().clear());
        assertThrows(UnsupportedOperationException.class, () -> r.byPlatform().put("x", List.of()));
        assertFalse(r.byPlatform().get("coupangeats").isEmpty());
        assertThrows(UnsupportedOperationException.class, () -> r.byPlatform().get("coupangeats").clear());
        assertThrows(UnsupportedOperationException.class, () -> bundles.get("1m").put("x", r));
    }

    /** 얼려도 byPlatform 순서(본문에 드러난다)와 값은 그대로다. */
    @Test
    void freezeKeepsPlatformOrderAndValue() {
        var raw = HistoryResponse.of(repo.current(), "청년피자", "1m", LocalDate.now(clock));
        var frozen = HistoryBundles.freeze(raw);
        assertEquals(raw, frozen);
        assertEquals(List.copyOf(raw.byPlatform().keySet()), List.copyOf(frozen.byPlatform().keySet()));
    }

    @Test
    void unknownRangeRejectedAndNothingStored() {
        assertThrows(IllegalArgumentException.class, () -> bundles.get("7y"));
        assertThrows(IllegalArgumentException.class, () -> bundles.get("청년피자", "7y"));
        assertEquals(0, calls.get());
        bundles.get("1m");
        assertEquals(1, calls.get());
    }

    @Test
    void concurrentSameRangeComputesOnce() throws Exception {
        int n = 8;
        var start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(n);
        try {
            List<Future<Map<String, HistoryResponse>>> fs = new ArrayList<>();
            for (int i = 0; i < n; i++) fs.add(pool.submit(() -> { start.await(); return bundles.get("1m"); }));
            start.countDown();
            for (var f : fs) assertSame(fs.get(0).get(), f.get());
        } finally {
            pool.shutdownNow();
        }
        assertEquals(1, calls.get());
    }

    @Test
    void unknownBrandIsNotStored() {
        int size = bundles.get("1m").size();
        var r = bundles.get("없는브랜드", "1m");
        assertTrue(r.best().isEmpty());
        assertEquals(size, bundles.get("1m").size());
    }

    @Test
    void knownBrandComesFromBundle() {
        assertSame(bundles.get("1m").get("청년피자"), bundles.get("청년피자", "1m"));
    }
}
