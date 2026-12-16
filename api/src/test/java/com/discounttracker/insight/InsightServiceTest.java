package com.discounttracker.insight;

import com.discounttracker.history.*;
import org.junit.jupiter.api.Test;

import java.time.*;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class InsightServiceTest {

    static LocalDate d(String s) { return LocalDate.parse(s); }

    static BrandDay day(LocalDate date, String platform, String brand, DayState s, Integer max) {
        return new BrandDay(date, platform, brand, s, null, max);
    }

    /** from부터 n일, 모든 앱이 수집된 날로 둔다. */
    static Map<LocalDate, Set<String>> cov(LocalDate from, int n) {
        Map<LocalDate, Set<String>> m = new TreeMap<>();
        for (int i = 0; i < n; i++) m.put(from.plusDays(i), Set.copyOf(InsightService.PLATFORMS));
        return m;
    }

    static List<InsightService.Series> series(List<BrandDay> days, Map<LocalDate, Set<String>> cov) {
        var h = new OfferHistory(days, cov);
        return InsightService.series(h, new ArrayList<>(h.coverage().keySet()));
    }

    static BrandDay cday(LocalDate date, String platform, String amountBrand, int max, String certainty) {
        return new BrandDay(date, platform, amountBrand, DayState.PUBLISHED, null, max, certainty);
    }

    /** 30일 동안 매일 (앱, 금액, certainty) 행을 둔 앱 비교 withCarried. */
    @SuppressWarnings("unchecked")
    static Map<String, Object> compare30(Object[]... rows) {
        LocalDate s = d("2026-09-14");
        List<BrandDay> days = new ArrayList<>();
        for (int i = 0; i < 30; i++)
            for (Object[] r : rows) days.add(cday(s.plusDays(i), (String) r[0], "BBQ", (Integer) r[1], (String) r[2]));
        var body = InsightService.compute(new OfferHistory(days, cov(s, 30)), List.of(),
                ZonedDateTime.of(2026, 11, 18, 9, 0, 0, 0, ZoneId.of("Asia/Seoul")));
        return (Map<String, Object>) ((Map<String, Object>) body.get("compare")).get("withCarried");
    }

    @SuppressWarnings("unchecked")
    static Object shareOf(Map<String, Object> c, String platform) { return ((Map<String, Object>) c.get("share")).get(platform); }

    @Test
    void randomPairIsDroppedFromCompareAndRestAreCompared() {
        var c = compare30(new Object[]{"baemin", 5000, "random"}, new Object[]{"yogiyo", 4000, "exact"},
                new Object[]{"coupangeats", 3000, "exact"});
        assertEquals(30, c.get("n"));
        assertEquals(0.0, shareOf(c, "baemin"));
        assertEquals(1.0, shareOf(c, "yogiyo"));
    }

    @Test
    void randomPairLeavingOneAppRemovesTheDayFromDenominator() {
        var c = compare30(new Object[]{"baemin", 5000, "random"}, new Object[]{"yogiyo", 4000, "exact"});
        assertEquals(0, c.get("n"));
    }

    @Test
    void unknownCertaintyStillCounts() {
        var c = compare30(new Object[]{"baemin", 5000, "unknown"}, new Object[]{"yogiyo", 4000, "exact"});
        assertEquals(30, c.get("n"));
        assertEquals(1.0, shareOf(c, "baemin"));
    }

    @Test
    void missingCertaintyOldRowStillCounts() {
        var c = compare30(new Object[]{"baemin", 5000, null}, new Object[]{"yogiyo", 4000, null});
        assertEquals(30, c.get("n"));
        assertEquals(1.0, shareOf(c, "baemin"));
    }

    @Test
    void randomIsCarriedWithTheCarriedAmount() {
        LocalDate s = d("2026-10-01");
        var bbq = series(List.of(cday(s, "baemin", "BBQ", 5000, "random")), cov(s, 3)).get(0);
        assertArrayEquals(new boolean[]{true, true, true}, bbq.random);
    }

    @Test
    void unseenDaysAreCarriedOrNullNeverZeroAndAbsentIsZero() {
        LocalDate s = d("2026-10-01");
        var all = series(List.of(
                day(s, "baemin", "BBQ", DayState.PUBLISHED, 3000),
                day(s.plusDays(1), "baemin", "BBQ", DayState.UNCOLLECTED, null),
                // 10-03은 행이 없다
                day(s.plusDays(3), "baemin", "BBQ", DayState.ABSENT, null),
                // 처음부터 못 본 쌍은 값이 없다(0이 아니다)
                day(s, "yogiyo", "BBQ", DayState.UNKNOWN, null)), cov(s, 4));
        var bbq = all.stream().filter(x -> x.platform.equals("baemin")).findFirst().orElseThrow();
        assertArrayEquals(new Integer[]{3000, 3000, 3000, 0}, bbq.v);
        assertArrayEquals(new boolean[]{true, false, false, true}, bbq.obs);
        var yogiyo = all.stream().filter(x -> x.platform.equals("yogiyo")).findFirst().orElseThrow();
        assertArrayEquals(new Integer[]{null, null, null, null}, yogiyo.v);
    }

    @Test
    @SuppressWarnings("unchecked")
    void moversCompareWeekToSameDaysLastWeekAndSkipUnobservedOrExpired() {
        LocalDate s = d("2026-11-30"); // 월요일. 마지막 날 12-09(수) → 이번 주 12-07~09, 지난 주 11-30~12-02
        var all = series(List.of(
                day(s.plusDays(1), "baemin", "A", DayState.PUBLISHED, 3000),
                day(s.plusDays(8), "baemin", "A", DayState.PUBLISHED, 5000),
                day(s.plusDays(1), "baemin", "B", DayState.PUBLISHED, 4000),
                new BrandDay(s.plusDays(8), "baemin", "B", DayState.ABSENT, WithheldReason.EXPIRED, null),
                day(s.plusDays(4), "baemin", "C", DayState.PUBLISHED, 1000), // 지난 주 범위 밖(금)
                day(s.plusDays(8), "baemin", "C", DayState.PUBLISHED, 2000)), cov(s, 10));
        var m = InsightService.movers(all, new ArrayList<>(cov(s, 10).keySet()));
        assertEquals(List.of(Map.of("brand", "A", "platform", "baemin", "from", 3000, "to", 5000)), m.get("up"));
        assertEquals(List.of(), m.get("down"));
    }

    @Test
    void carryStopsAfterFourteenDays() {
        LocalDate s = d("2026-10-01");
        var bbq = series(List.of(day(s, "ddangyo", "BBQ", DayState.PUBLISHED, 5000)), cov(s, 16)).get(0);
        assertEquals(5000, bbq.v[14]);
        assertNull(bbq.v[15]);
    }

    @Test
    void shareIsNullBelowThirtyComparisons() {
        // 두 앱이 같은 브랜드를 매일 할인한다. 쿠팡이츠가 늘 더 크다. 비교 수 = 날 수.
        for (int n : new int[]{29, 30}) {
            LocalDate s = d("2026-09-14");
            List<BrandDay> days = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                days.add(day(s.plusDays(i), "baemin", "BBQ", DayState.PUBLISHED, 3000));
                days.add(day(s.plusDays(i), "coupangeats", "BBQ", DayState.PUBLISHED, 5000));
            }
            var body = InsightService.compute(new OfferHistory(days, cov(s, n)), List.of(),
                    ZonedDateTime.of(2026, 11, 18, 9, 0, 0, 0, ZoneId.of("Asia/Seoul")));
            @SuppressWarnings("unchecked")
            var withCarried = (Map<String, Object>) ((Map<String, Object>) body.get("compare")).get("withCarried");
            @SuppressWarnings("unchecked")
            var share = (Map<String, Object>) withCarried.get("share");
            assertEquals(n, withCarried.get("n"));
            if (n < 30) assertNull(share.get("coupangeats"));
            else assertEquals(1.0, share.get("coupangeats"));
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void trendDayCarriesMaxAndSumOfBrandsOnDiscount() {
        LocalDate s = d("2026-10-01");
        var h = new OfferHistory(List.of(
                day(s, "baemin", "BBQ", DayState.PUBLISHED, 3000),
                day(s, "baemin", "bhc", DayState.PUBLISHED, 5000),
                day(s, "yogiyo", "BBQ", DayState.ABSENT, null)), cov(s, 1));
        var out = InsightService.compute(h, List.of(), s.atStartOfDay(ZoneId.of("Asia/Seoul")));
        var days = (List<Map<String, Object>>) ((Map<String, Object>) out.get("trend")).get("days");
        var last = days.get(days.size() - 1);
        assertEquals(5000, ((Map<String, Object>) last.get("max")).get("baemin"));
        assertEquals(8000, ((Map<String, Object>) last.get("sum")).get("baemin"));
        assertNull(((Map<String, Object>) last.get("max")).get("yogiyo"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void todayKeepsUnseenAppNullTopPerAppAndCountsRestartAsNew() {
        LocalDate s = d("2026-10-01");
        List<BrandDay> days = new ArrayList<>();
        // 배민 4곳이 땡겨요보다 모두 크다. 전체 3개로 자르면 땡겨요가 안 남는다.
        for (int k = 0; k < 4; k++) days.add(day(s.plusDays(9), "baemin", "b" + k, DayState.PUBLISHED, 9000 + k));
        days.add(day(s.plusDays(9), "ddangyo", "d0", DayState.PUBLISHED, 1000));
        // 요기요는 못 본 날만 있다
        days.add(day(s.plusDays(9), "yogiyo", "y0", DayState.UNKNOWN, null));
        // 쿠팡이츠: 10-01 할인 → 10-05 없음 → 10-10 다시 할인(처음 본 날은 7일 전이지만 새 할인이다)
        days.add(day(s, "coupangeats", "c0", DayState.PUBLISHED, 3000));
        days.add(day(s.plusDays(4), "coupangeats", "c0", DayState.ABSENT, null));
        days.add(day(s.plusDays(9), "coupangeats", "c0", DayState.PUBLISHED, 3000));
        var out = InsightService.compute(new OfferHistory(days, cov(s, 10)), List.of(), s.plusDays(9).atStartOfDay(ZoneId.of("Asia/Seoul")));
        var today = (Map<String, Object>) out.get("today");
        var active = (Map<String, Object>) today.get("activeBrands");
        assertNull(active.get("yogiyo"));
        assertEquals(4, active.get("baemin"));
        var top = (List<Map<String, Object>>) today.get("top");
        assertEquals(List.of("b3", "b2", "b1"), top.stream().filter(t -> t.get("platform").equals("baemin")).map(t -> t.get("brand")).toList());
        assertTrue(top.stream().anyMatch(t -> t.get("brand").equals("d0")));
        assertEquals(6, today.get("newThisWeek")); // 배민 4, 땡겨요 1, 다시 나온 쿠팡이츠 1
    }

    @Test
    void remainingUsesLatestLiveTierEnd() {
        LocalDate today = d("2026-11-18");
        var o = com.discounttracker.offer.OfferRecord.builder("baemin", "BBQ").expiresAt("2026-11-17")
                .tiers(List.of(new com.discounttracker.offer.DiscountTier(null, 3000, null, null, null, null, "2026-11-25"),
                        new com.discounttracker.offer.DiscountTier(null, 2000, null, null, null, null, "2026-11-10")))
                .build();
        assertEquals(7, InsightService.remaining(o, today));
        var noDate = com.discounttracker.offer.OfferRecord.builder("baemin", "BBQ").build();
        assertNull(InsightService.remaining(noDate, today));
    }

    @Test
    @SuppressWarnings("unchecked")
    void trendDayCarriesFirstComeCountOrNullWhenUnknown() {
        LocalDate s = d("2026-10-01");
        var h = new OfferHistory(List.of(day(s, "baemin", "BBQ", DayState.PUBLISHED, 3000)), cov(s, 2),
                Map.of(s.plusDays(1), Map.of("baemin", 4)));
        var out = InsightService.compute(h, List.of(), s.plusDays(1).atStartOfDay(ZoneId.of("Asia/Seoul")));
        var days = (List<Map<String, Object>>) ((Map<String, Object>) out.get("trend")).get("days");
        assertNull(((Map<String, Object>) days.get(0).get("firstCome")).get("baemin"));
        assertEquals(4, ((Map<String, Object>) days.get(1).get("firstCome")).get("baemin"));
        assertEquals(0, ((Map<String, Object>) days.get(1).get("firstCome")).get("yogiyo"));
    }
}
