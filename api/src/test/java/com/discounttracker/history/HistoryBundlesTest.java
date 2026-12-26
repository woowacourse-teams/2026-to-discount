package com.discounttracker.history;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.ByteArrayResource;
import tools.jackson.databind.json.JsonMapper;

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
import java.util.TreeMap;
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

    @Test
    void nextDayComputesAgainAndShiftsStart() {
        var before = bundles.get("1m");
        clock.now = clock.now.plusSeconds(86400);
        var after = bundles.get("1m");
        assertNotSame(before, after);
        assertEquals(2, calls.get());
        assertEquals(LocalDate.parse("2026-09-10"), HistoryResponse.from("1m", LocalDate.now(clock))); // 시작일이 하루 밀렸다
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

    /** 계약: 캐시 묶음과 고치기 전 방식의 본문이 글자까지 같다. */
    @Test
    void bodyEqualsUncachedComputation() {
        file.body = TWO;
        repo.reload();
        var mapper = JsonMapper.builderWithJackson2Defaults().build();
        var h = repo.current();
        var today = LocalDate.now(clock);
        for (String range : List.of("1m", "3m", "all")) {
            Map<String, HistoryResponse> old = new TreeMap<>();
            for (String b : h.brands()) old.put(b, HistoryResponse.of(h, b, range, today));
            var real = new HistoryBundles(repo, clock);
            assertEquals(mapper.writeValueAsString(old), mapper.writeValueAsString(real.get(range)));
            assertEquals(mapper.writeValueAsString(old.get("청년피자")), mapper.writeValueAsString(real.get("청년피자", range)));
        }
    }
}
