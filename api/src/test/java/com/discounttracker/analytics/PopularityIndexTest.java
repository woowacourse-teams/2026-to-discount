package com.discounttracker.analytics;

import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** 인기(2026-10-14): 링크나 배너를 누른 서로 다른 방문자 수. 오늘(24시간)과 이번 주(7일). */
class PopularityIndexTest {

    private static String ev(String ts, String event, String visitor, String brand, String extra) {
        return "{\"ts\":\"" + ts + "\",\"event\":\"" + event + "\",\"visitorId\":\"" + visitor + "\""
                + extra + ",\"props\":{\"brand\":\"" + brand + "\"}}";
    }

    @Test
    void countsPeopleNotClicksPerWindow(@TempDir Path dir) throws Exception {
        Path log = dir.resolve("events.jsonl");
        Files.writeString(log, String.join("\n",
                // 오늘: 한 사람이 bhc를 세 번 눌러도 1, 다른 사람이 배너로 1 → 2
                ev("2026-10-14T12:00:00+09:00", "offer_link_click", "v1", "bhc", ""),
                ev("2026-10-14T12:01:00+09:00", "offer_link_click", "v1", "bhc", ""),
                ev("2026-10-14T12:02:00+09:00", "offer_link_click", "v1", "bhc", ""),
                ev("2026-10-14T12:03:00+09:00", "banner_click", "v2", "bhc", ""),
                // 어제(24~48시간 전): 등락용 yesterday와 이번 주에 든다
                ev("2026-10-13T10:00:00+09:00", "offer_link_click", "v9", "BBQ", ""),
                // 사흘 전: 이번 주에만 든다
                ev("2026-10-11T12:00:00+09:00", "offer_link_click", "v3", "bhc", ""),
                ev("2026-10-11T12:00:00+09:00", "offer_link_click", "v3", "BBQ", ""),
                // 8일 전, 펼침, 노출, 개발 접속, 크롤러, 방문자 없음은 안 센다
                ev("2026-10-06T12:00:00+09:00", "offer_link_click", "v4", "bhc", ""),
                ev("2026-10-14T12:04:00+09:00", "brand_expand", "v5", "bhc", ""),
                ev("2026-10-14T12:05:00+09:00", "brand_impression", "v6", "bhc", ""),
                ev("2026-10-14T12:06:00+09:00", "offer_link_click", "v7", "bhc", ",\"dev\":true"),
                ev("2026-10-14T12:07:00+09:00", "offer_link_click", "v8", "BBQ", ",\"bot\":\"Googlebot\""),
                "{\"ts\":\"2026-10-14T12:08:00+09:00\",\"event\":\"offer_link_click\",\"props\":{\"brand\":\"bhc\"}}",
                "not json",
                ""), StandardCharsets.UTF_8);
        Clock clock = Clock.fixed(Instant.parse("2026-10-14T06:00:00Z"), ZoneId.of("Asia/Seoul"));
        PopularityIndex idx = new PopularityIndex(new EventLog(log.toString(), new ObjectMapper()), new ObjectMapper(), clock);

        // 금액 없는 누름은 열쇠가 ANY라 live가 빈 집합이어도 센다
        int[] bhc = idx.liveCounts("bhc", Set.of());
        int[] bbq = idx.liveCounts("BBQ", Set.of());
        assertEquals(2, bhc[1]);
        assertEquals(3, bhc[0]);      // v1, v2, v3
        assertEquals(0, bbq[1]);
        assertEquals(2, bbq[0]);      // v3, v9. 크롤러 v8은 안 센다
        assertEquals(1, bbq[2]);      // v9만
        assertEquals(0, bhc[2]);
        assertEquals(0, idx.liveCounts("없는브랜드", Set.of())[0]);
    }

    /** 사람 키(ipHash)가 날마다 바뀌면 같은 방문자가 7일 창에서 날짜 수만큼 센다. 주석의 "날짜별 사람 수의 합"(#539). */
    @Test
    void weekCountIsSumOfPerDayPeopleWhenKeyChangesDaily(@TempDir Path dir) throws Exception {
        Path log = dir.resolve("events.jsonl");
        Files.writeString(log, String.join("\n",
                ev("2026-10-12T12:00:00+09:00", "offer_link_click", "v1", "bhc", ",\"ipHash\":\"d1\""),
                ev("2026-10-13T12:00:00+09:00", "offer_link_click", "v1", "bhc", ",\"ipHash\":\"d2\""),
                ev("2026-10-14T12:00:00+09:00", "offer_link_click", "v1", "bhc", ",\"ipHash\":\"d3\""),
                ""), StandardCharsets.UTF_8);
        Clock clock = Clock.fixed(Instant.parse("2026-10-14T06:00:00Z"), ZoneId.of("Asia/Seoul"));
        PopularityIndex idx = new PopularityIndex(new EventLog(log.toString(), new ObjectMapper()), new ObjectMapper(), clock);

        int[] c = idx.liveCounts("bhc", Set.of());
        assertEquals(3, c[0]);
        assertEquals(1, c[1]);
    }

    /** 24시간 창도 자정을 걸치면 키가 바뀌어 한 사람이 둘로 센다(#539). */
    @Test
    void dayCountSplitsOnePersonAcrossMidnightKeyChange(@TempDir Path dir) throws Exception {
        Path log = dir.resolve("events.jsonl");
        Files.writeString(log, String.join("\n",
                ev("2026-10-13T23:30:00+09:00", "offer_link_click", "v1", "bhc", ",\"ipHash\":\"d1\""),
                ev("2026-10-14T00:30:00+09:00", "offer_link_click", "v1", "bhc", ",\"ipHash\":\"d2\""),
                ""), StandardCharsets.UTF_8);
        Clock clock = Clock.fixed(Instant.parse("2026-10-13T16:00:00Z"), ZoneId.of("Asia/Seoul"));
        PopularityIndex idx = new PopularityIndex(new EventLog(log.toString(), new ObjectMapper()), new ObjectMapper(), clock);

        assertEquals(2, idx.liveCounts("bhc", Set.of())[1]);
    }

    /** 내려간 오퍼(앱|금액)를 누른 사람은 인기에서 빠진다. 배너 누름은 금액이 없어 센다(2026-11-29 교촌치킨 배민 6천원). */
    @Test
    void liveCountsSkipClicksOnOffersNoLongerShown(@TempDir Path dir) throws Exception {
        Path log = dir.resolve("events.jsonl");
        String b6 = "{\"ts\":\"2026-10-14T12:00:00+09:00\",\"event\":\"offer_link_click\",\"visitorId\":\"%s\","
                + "\"props\":{\"brand\":\"교촌치킨\",\"platform\":\"%s\",\"amount\":\"%d\"}}";   // 원장은 글자로 적는다
        Files.writeString(log, String.join("\n",
                String.format(b6, "v1", "baemin", 6000),
                String.format(b6, "v2", "baemin", 6000),
                String.format(b6, "v3", "coupangeats", 6000),
                ev("2026-10-14T12:03:00+09:00", "banner_click", "v4", "교촌치킨", ""),
                ""), StandardCharsets.UTF_8);
        Clock clock = Clock.fixed(Instant.parse("2026-10-14T06:00:00Z"), ZoneId.of("Asia/Seoul"));
        PopularityIndex idx = new PopularityIndex(new EventLog(log.toString(), new ObjectMapper()), new ObjectMapper(), clock);

        int[] all = idx.liveCounts("교촌치킨", Set.of(PopularityIndex.offerKey("baemin", 6000), PopularityIndex.offerKey("coupangeats", 6000)));
        assertEquals(4, all[1]);
        int[] live = idx.liveCounts("교촌치킨", java.util.Set.of(PopularityIndex.offerKey("coupangeats", 6000)));
        assertEquals(2, live[0]);   // v3, 배너 v4
        assertEquals(2, live[1]);
    }

    /** 다시 셀 때 새로 붙은 누름만 더 읽는다. 7일이 지난 누름은 표에서 빠진다. */
    @Test
    void addsNewClicksAndDropsOldOnReload(@TempDir Path dir) throws Exception {
        Path log = dir.resolve("events.jsonl");
        Files.writeString(log, ev("2026-10-14T12:00:00+09:00", "offer_link_click", "v1", "bhc", "") + "\n",
                StandardCharsets.UTF_8);
        java.util.concurrent.atomic.AtomicReference<Instant> now =
                new java.util.concurrent.atomic.AtomicReference<>(Instant.parse("2026-10-14T06:00:00Z"));
        Clock clock = new Clock() {
            public ZoneId getZone() { return ZoneId.of("Asia/Seoul"); }
            public Clock withZone(ZoneId z) { return this; }
            public Instant instant() { return now.get(); }
        };
        PopularityIndex idx = new PopularityIndex(new EventLog(log.toString(), new ObjectMapper()), new ObjectMapper(), clock);
        assertEquals(1, idx.liveCounts("bhc", Set.of())[1]);

        Files.writeString(log, ev("2026-10-14T13:00:00+09:00", "offer_link_click", "v2", "bhc", "") + "\n",
                StandardCharsets.UTF_8, java.nio.file.StandardOpenOption.APPEND);
        idx.reload();
        assertEquals(2, idx.liveCounts("bhc", Set.of())[1]);

        now.set(Instant.parse("2026-10-22T06:00:00Z"));          // 8일 뒤
        idx.reload();
        assertEquals(0, idx.liveCounts("bhc", Set.of())[0]);
    }

    /** 집계는 24시간, 등락은 갱신 주기: previous는 직전 갱신 때의 오늘 사람 수다(2026-10-20 사용자). */
    @Test
    void previousIsTheTodayCountOfTheLastRefresh(@TempDir Path dir) throws Exception {
        Path log = dir.resolve("events.jsonl");
        Files.writeString(log, ev("2026-10-14T12:00:00+09:00", "offer_link_click", "v1", "bhc", "") + "\n",
                StandardCharsets.UTF_8);
        Clock clock = Clock.fixed(Instant.parse("2026-10-14T06:00:00Z"), ZoneId.of("Asia/Seoul"));
        PopularityIndex idx = new PopularityIndex(new EventLog(log.toString(), new ObjectMapper()), new ObjectMapper(), clock);

        assertEquals(1, idx.liveCounts("bhc", Set.of())[1]);
        assertEquals(1, idx.liveCounts("bhc", Set.of())[3]);     // 첫 계산: 직전이 없어 지금과 같다(전부 새로 든 것으로 보이지 않게)

        Files.writeString(log, ev("2026-10-14T13:00:00+09:00", "offer_link_click", "v2", "bhc", "") + "\n"
                + ev("2026-10-14T13:01:00+09:00", "offer_link_click", "v3", "BBQ", "") + "\n",
                StandardCharsets.UTF_8, java.nio.file.StandardOpenOption.APPEND);
        idx.reload();
        assertEquals(3, idx.liveCounts("bhc", Set.of())[1] + idx.liveCounts("BBQ", Set.of())[1]);
        assertEquals(1, idx.liveCounts("bhc", Set.of())[3]);     // 직전 갱신 때 bhc는 1명
        assertEquals(0, idx.liveCounts("BBQ", Set.of())[3]);     // BBQ는 그때 없었다

        idx.reload();                                // 새 누름 없이 한 번 더 — 직전 = 지금
        assertEquals(idx.liveCounts("bhc", Set.of())[1], idx.liveCounts("bhc", Set.of())[3]);
        assertEquals(idx.liveCounts("BBQ", Set.of())[1], idx.liveCounts("BBQ", Set.of())[3]);
    }
}
