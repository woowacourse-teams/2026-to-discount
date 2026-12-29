package com.discounttracker.history;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.LocalDate;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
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
            for (String brand : s.history().brands()) out.put(brand, freeze(compute.apply(s.history(), brand, k, s.today())));
            return Collections.unmodifiableMap(out);
        });
    }

    /**
     * 저장한 응답은 모든 요청과 스레드가 나눠 쓴다. 안쪽 목록과 맵까지 얼려, 누가 고쳐도 이후 응답이 조용히 바뀌지 않게 한다.
     * byPlatform은 순서가 본문에 드러나므로 Map.copyOf가 아니라 LinkedHashMap 사본을 감싼다.
     */
    static HistoryResponse freeze(HistoryResponse r) {
        Map<String, List<OfferHistory.Point>> byPlatform = new LinkedHashMap<>();
        r.byPlatform().forEach((p, series) -> byPlatform.put(p, List.copyOf(series)));
        return new HistoryResponse(r.brand(), List.copyOf(r.best()), r.summary(), Collections.unmodifiableMap(byPlatform));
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
