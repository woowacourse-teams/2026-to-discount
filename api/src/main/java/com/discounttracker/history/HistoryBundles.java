package com.discounttracker.history;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.LocalDate;
import java.util.Collections;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;

/**
 * GET /api/history 묶음(브랜드 → 이력 응답)을 (이력 참조, 오늘, range)마다 한 번만 계산해 들고 있는다.
 * 이력이 다시 읽혀 참조가 바뀌거나 날짜가 바뀌면 옛 묶음을 모두 버린다(InsightService의 Cached와 같은 판정).
 * range는 1m, 3m, all 셋만 열쇠가 된다 — 주소로 메모리를 늘릴 수 없다. 설계: docs/design/582-history-response-cache.md.
 */
@Component
public class HistoryBundles {

    /** 브랜드 하나의 응답을 만드는 함수. 운영은 HistoryResponse::of, 시험은 횟수를 센다. */
    @FunctionalInterface
    interface Compute {
        HistoryResponse apply(OfferHistory h, String brand, String range, LocalDate today);
    }

    private record Snapshot(OfferHistory history, LocalDate today,
                            ConcurrentHashMap<String, Map<String, HistoryResponse>> byRange) {}

    private final HistoryRepository repository;
    private final Clock clock;
    private final Compute compute;
    private volatile Snapshot snapshot;

    @Autowired
    public HistoryBundles(HistoryRepository repository, Clock clock) {
        this(repository, clock, HistoryResponse::of);
    }

    HistoryBundles(HistoryRepository repository, Clock clock, Compute compute) {
        this.repository = repository;
        this.clock = clock;
        this.compute = compute;
    }

    /** 모든 브랜드의 응답. 모르는 range면 IllegalArgumentException. */
    public Map<String, HistoryResponse> get(String range) {
        String r = range == null ? "1m" : range;
        Snapshot s = current();
        HistoryResponse.from(r, s.today()); // 열쇠에 넣기 전에 검사
        return bundle(s, r);
    }

    /** 브랜드 하나의 응답. 묶음에 없는 이름은 저장하지 않고 그 자리에서 만든다. */
    public HistoryResponse get(String brand, String range) {
        String r = range == null ? "1m" : range;
        Snapshot s = current();
        HistoryResponse.from(r, s.today());
        HistoryResponse hit = bundle(s, r).get(brand);
        return hit != null ? hit : compute.apply(s.history(), brand, r, s.today());
    }

    private Map<String, HistoryResponse> bundle(Snapshot s, String range) {
        return s.byRange().computeIfAbsent(range, k -> {
            Map<String, HistoryResponse> out = new TreeMap<>();
            for (String brand : s.history().brands()) out.put(brand, compute.apply(s.history(), brand, k, s.today()));
            return Collections.unmodifiableMap(out);
        });
    }

    private Snapshot current() {
        OfferHistory h = repository.current();
        LocalDate today = LocalDate.now(clock);
        Snapshot s = snapshot;
        if (s != null && s.history() == h && s.today().equals(today)) return s;
        synchronized (this) {
            s = snapshot;
            if (s != null && s.history() == h && s.today().equals(today)) return s;
            return snapshot = new Snapshot(h, today, new ConcurrentHashMap<>());
        }
    }
}
