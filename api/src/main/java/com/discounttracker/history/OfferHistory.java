package com.discounttracker.history;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;

/** 날짜별 하루 상태 모음. 신규 판정과 최고 할인 그래프가 이것만 읽는다(설계 2026-10-09). */
public final class OfferHistory {

    public enum Novelty {
        NEW, NOT_NEW, UNKNOWN;

        public Boolean asBoolean() { return this == UNKNOWN ? null : this == NEW; }
    }

    public record Point(LocalDate date, Integer amount, String line, String reason) {}

    public record Summary(Integer maxEver, LocalDate maxEverOn, Integer current, Integer daysSinceHigher) {}

    private final Map<String, Map<LocalDate, BrandDay>> byPair = new HashMap<>();
    private final Map<String, NavigableMap<LocalDate, List<BrandDay>>> byBrand = new HashMap<>();
    private final NavigableMap<LocalDate, Set<String>> coverage;
    private final List<BrandDay> days;
    private final Map<LocalDate, Map<String, Integer>> firstCome;

    public OfferHistory(List<BrandDay> days, Map<LocalDate, Set<String>> coverage) {
        this(days, coverage, Map.of());
    }

    /** firstCome: 날짜별 앱별 한정(선착순) 오퍼 수. 날짜가 없으면 그날은 모름이다. */
    public OfferHistory(List<BrandDay> days, Map<LocalDate, Set<String>> coverage,
                        Map<LocalDate, Map<String, Integer>> firstCome) {
        this.firstCome = Map.copyOf(firstCome);
        this.coverage = new TreeMap<>(coverage);
        this.days = List.copyOf(days);
        for (BrandDay d : days) {
            byPair.computeIfAbsent(d.platform() + "|" + d.brand(), k -> new HashMap<>()).put(d.date(), d);
            byBrand.computeIfAbsent(d.brand(), k -> new TreeMap<>())
                    .computeIfAbsent(d.date(), k -> new ArrayList<>()).add(d);
        }
    }

    public static OfferHistory empty() { return new OfferHistory(List.of(), Map.of()); }

    public boolean isEmpty() { return coverage.isEmpty(); }

    /** 이력이 있는 브랜드 이름(묶음 응답용). */
    public Set<String> brands() { return Collections.unmodifiableSet(byBrand.keySet()); }

    /** 원장 행 전부(인사이트 집계용). */
    public List<BrandDay> days() { return days; }

    /** 그날 앱별 한정 오퍼 수. 그날 기록이 없으면 null(모름), 있는데 그 앱이 없으면 0. */
    public Integer firstCome(LocalDate date, String platform) {
        Map<String, Integer> day = firstCome.get(date);
        return day == null ? null : day.getOrDefault(platform, 0);
    }

    /** 날짜별 수집된 앱(인사이트 집계용). */
    public NavigableMap<LocalDate, Set<String>> coverage() { return Collections.unmodifiableNavigableMap(coverage); }

    static final int GAP_LOOKBACK_DAYS = 14;

    public Novelty novelty(String platform, String brand, int amount, LocalDate today) {
        // 끊겼다가(줄 없음, ABSENT) 같은 금액으로 돌아온 것은 신규가 아니다. 마지막으로 본 금액보다 커야 신규다(사용자 2026-11-25).
        Map<LocalDate, BrandDay> pair = byPair.getOrDefault(platform + "|" + brand, Map.of());
        boolean gap = false;
        for (var e : coverage.subMap(today.minusDays(GAP_LOOKBACK_DAYS), true, today, false).descendingMap().entrySet()) {
            if (!e.getValue().contains(platform)) continue;
            BrandDay day = pair.get(e.getKey());
            if (day == null || day.state() == DayState.ABSENT) { gap = true; continue; }
            Integer max = day.trustedAmount();
            if (day.collected() && max != null) return amount > max ? Novelty.NEW : Novelty.NOT_NEW;
        }
        return gap ? Novelty.NEW : Novelty.UNKNOWN;
    }

    public List<Point> bestSeries(String brand, LocalDate from, LocalDate to) { return bestSeries(brand, null, from, to); }

    /** platform이 null이면 모든 앱 중 최고, 아니면 그 앱 하나만 본다. 못 본 날 판정도 그 앱이 수집된 날 기준이다. */
    public List<Point> bestSeries(String brand, String platform, LocalDate from, LocalDate to) {
        if (coverage.isEmpty() || to.isBefore(coverage.firstKey())) return List.of();
        NavigableMap<LocalDate, List<BrandDay>> mine = byBrand.getOrDefault(brand, new TreeMap<>());
        List<Point> out = new ArrayList<>();
        Integer lastSolid = null;
        for (var e : coverage.subMap(coverage.firstKey(), true, to, true).entrySet()) {
            LocalDate date = e.getKey();
            List<BrandDay> that = mine.getOrDefault(date, List.of()).stream()
                    .filter(d -> platform == null || platform.equals(d.platform())).toList();
            Integer best = that.stream().map(BrandDay::trustedAmount).filter(Objects::nonNull).max(Integer::compare).orElse(null);
            Point p = null;
            if (best != null) {
                lastSolid = best;
                p = new Point(date, best, "solid", null);
            } else if (that.stream().anyMatch(BrandDay::untrusted)) {
                if (lastSolid != null) {
                    String reason = that.stream().filter(d -> d.state() == DayState.WITHHELD && d.reason() != null)
                            .map(d -> d.reason().key()).findFirst().orElse(null);
                    p = new Point(date, lastSolid, "carried", reason);
                }
            } else if (lastSolid != null && (platform == null ? !e.getValue().isEmpty() : e.getValue().contains(platform))) {
                p = new Point(date, null, "break", null);
            }
            if (p != null && !date.isBefore(from)) out.add(p);
        }
        return out;
    }

    public Summary summary(String brand, LocalDate today) { return summary(brand, null, today); }

    public Summary summary(String brand, String platform, LocalDate today) {
        LocalDate first = coverage.isEmpty() ? today : coverage.firstKey();
        List<Point> all = bestSeries(brand, platform, first, today);
        Integer maxEver = null;
        LocalDate maxOn = null;
        for (Point p : all) {
            if ("solid".equals(p.line()) && (maxEver == null || p.amount() > maxEver)) {
                maxEver = p.amount();
                maxOn = p.date();
            }
        }
        Point last = all.isEmpty() ? null : all.get(all.size() - 1);
        Integer current = last != null && last.date().equals(today) ? last.amount() : null;
        Integer since = null;
        if (current != null) {
            for (int i = all.size() - 2; i >= 0; i--) {
                Point p = all.get(i);
                if ("solid".equals(p.line()) && p.amount() >= current) {
                    since = (int) ChronoUnit.DAYS.between(p.date(), today);
                    break;
                }
            }
        }
        return new Summary(maxEver, maxOn, current, since);
    }
}
