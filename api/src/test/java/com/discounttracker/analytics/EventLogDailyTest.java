package com.discounttracker.analytics;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.env.MockEnvironment;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 방문 기록을 하루 한 파일로 나눈 뒤에도 설문 대상, PMF 설문, 인기 순위가 한 파일일 때와 같은지 본다(ADR-011).
 * 기준은 늘 "모든 줄이 events.jsonl 하나에 있을 때 처음부터 센 값"이다.
 */
class EventLogDailyTest {

    private static final ZoneId KST = ZoneId.of("Asia/Seoul");
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final int VISITORS = 60;
    private static final String[] BRANDS = {"bhc", "BBQ", "교촌"};
    /** 자료의 끝. 시작은 그 120일 전이다. */
    private static final Instant NOW = Instant.parse("2026-12-30T06:00:00Z");
    private final Clock clock = Clock.fixed(NOW, KST);

    @TempDir Path dir;
    private Path one;     // 기준: 한 파일
    private Path many;    // 나눈 쪽

    @BeforeEach
    void setUp() throws Exception {
        one = Files.createDirectories(dir.resolve("one")).resolve("events.jsonl");
        many = Files.createDirectories(dir.resolve("many")).resolve("events.jsonl");
    }

    /** 시간순 자료. 개발 접속, 봇, 깨진 줄, Z 시각, 쿠폰 설문 답, PMF 답과 닫음과 안내가 섞인다. */
    private static List<String> lines(long seed, int n) {
        Random r = new Random(seed);
        List<String> out = new ArrayList<>();
        long span = 120L * 86400;
        for (int i = 0; i < n; i++) {
            if (r.nextInt(80) == 0) out.add("not json");
            Instant at = NOW.minusSeconds(span - span * i / n);
            String ts = r.nextInt(20) == 0 ? at.toString() : at.atZone(KST).toOffsetDateTime().toString();
            int v = r.nextInt(VISITORS);
            ObjectNode e = MAPPER.createObjectNode();
            e.put("ts", ts).put("visitorId", "v" + v).put("sessionId", "s" + v + "_" + i / 400);
            e.put("ipHash", "ip" + v % 40);
            ObjectNode props = e.putObject("props");
            int kind = r.nextInt(100);
            if (kind < 45) e.put("event", "page_view");
            else if (kind < 80) {
                e.put("event", r.nextBoolean() ? "offer_link_click" : "banner_click");
                props.put("brand", BRANDS[r.nextInt(BRANDS.length)]).put("platform", "baemin").put("amount", "" + 1000 * (1 + r.nextInt(3)));
            } else if (kind < 83) {
                e.put("event", "survey_answer");
                props.put("rewarded", "" + r.nextBoolean());
            } else if (kind < 90) {
                e.put("event", "survey_interaction");
                props.put("surveyId", PmfSurveyService.ID).put("action", "assigned");
            } else if (kind < 92) {
                e.put("event", "survey_answer");
                props.put("surveyId", PmfSurveyService.ID).put("rewarded", "false").put("round", "" + (1 + r.nextInt(2)))
                        .put("choice", "very_disappointed");
            } else if (kind == 92 && v % 5 == 0) {
                e.put("event", "survey_closed");
                props.put("surveyId", PmfSurveyService.ID);
            } else e.put("event", "brand_expand");
            if (v % 17 == 0 && r.nextInt(10) == 0) e.put("dev", true);
            if (v % 19 == 0 && r.nextInt(10) == 0) e.put("bot", "x");
            out.add(e.toString());
        }
        return out;
    }

    private static void append(Path file, List<String> lines) throws Exception {
        Files.createDirectories(file.getParent());
        Files.write(file, lines, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
    }

    /** 줄의 서울 날짜. 못 읽는 줄은 앞줄과 같은 날(설계 2절). */
    private static Map<String, List<String>> byDay(List<String> lines) {
        Map<String, List<String>> out = new TreeMap<>();
        String day = null;
        for (String l : lines) {
            if (l.startsWith("{")) {
                day = OffsetDateTime.parse(MAPPER.readTree(l).path("ts").asString()).atZoneSameInstant(KST).toLocalDate().toString();
            }
            if (day != null) out.computeIfAbsent(day, k -> new ArrayList<>()).add(l);
        }
        return out;
    }

    /** 운영 도구가 하는 나누기. 날짜 파일을 before/에 두고, events.jsonl의 이름을 바꾸는 것으로 끝낸다. */
    private void prepareSplit() throws Exception {
        EventLogFiles f = new EventLogFiles(many);
        for (var e : byDay(Files.readAllLines(many)).entrySet()) append(f.before(e.getKey()), e.getValue());
    }

    private void commitSplit() throws Exception {
        Files.move(many, new EventLogFiles(many).whole());
    }

    /** 운영 도구가 하는 삭제. 방문자 표를 먼저 쓰고 원본을 지운다. */
    private void purge(List<String> all, String through, boolean deleteFiles) throws Exception {
        EventLogFiles f = new EventLogFiles(many);
        ObjectNode table = MAPPER.createObjectNode();
        table.put("version", 1).put("through", through);
        ObjectNode visitors = table.putObject("visitors");
        for (var e : byDay(all).entrySet()) {
            if (e.getKey().compareTo(through) > 0) break;
            for (String l : e.getValue()) if (l.startsWith("{")) addToTable(visitors, e.getKey(), MAPPER.readTree(l));
        }
        Files.write(f.table(), MAPPER.writeValueAsBytes(table));
        if (!deleteFiles) return;
        long bytes = Files.size(f.whole());
        Files.writeString(f.whole().resolveSibling("done.json"), "{\"bytes\":" + bytes + "}");
        Files.writeString(f.whole().getParent().resolveSibling("purged.json"), "{\"through\":\"" + through + "\"}");
        Files.delete(f.whole());
        for (String d : f.beforeDays()) if (d.compareTo(through) <= 0) Files.delete(f.before(d));
        for (String d : f.days()) if (d.compareTo(through) <= 0) Files.delete(f.day(d));
    }

    private static void addToTable(ObjectNode visitors, String day, JsonNode e) {
        boolean dev = e.path("dev").asBoolean(false);
        if (!dev && e.hasNonNull("bot")) return;
        String id = e.path("visitorId").asString();
        ObjectNode v = visitors.has(id) ? (ObjectNode) visitors.get(id) : visitors.putObject(id);
        v.put("last", day);
        if (dev) {
            v.put("dev", true);
            return;
        }
        if (!v.has("days")) v.putArray("days");
        boolean known = false;
        for (JsonNode d : v.get("days")) known |= d.asString().equals(day);
        if (!known) ((tools.jackson.databind.node.ArrayNode) v.get("days")).add(day);
        String event = e.path("event").asString();
        JsonNode p = e.path("props");
        if (event.equals("offer_link_click") || event.equals("banner_click")) {
            ObjectNode c = v.has("clicks") ? (ObjectNode) v.get("clicks") : v.putObject("clicks");
            c.put(day, c.path(day).asInt(0) + 1);
        }
        if (event.equals("survey_answer") && !"false".equals(p.path("rewarded").asString(""))) v.put("answered", true);
        if (PmfSurveyService.ID.equals(p.path("surveyId").asString(""))) {
            if (event.equals("survey_closed")) v.put("pmfClosed", true);
            if (event.equals("survey_answer")) {
                v.put("pmfRounds", Math.max(v.path("pmfRounds").asInt(0), Integer.parseInt(p.path("round").asString("1"))));
                v.put("pmfLast", day);
            }
        }
    }

    // ---- 세 집계의 값 -----------------------------------------------------------

    private SurveyEligibility survey(Path log, boolean snapshot) {
        return new SurveyEligibility(new EventLog(log.toString(), MAPPER), clock, snapshot, SurveyEligibility.MAX_VISITORS);
    }

    private PopularityIndex popularity(Path log, boolean snapshot) {
        return new PopularityIndex(new EventLog(log.toString(), MAPPER), MAPPER, clock, snapshot);
    }

    private PmfSurveyService pmf(Path log) {
        return new PmfSurveyService(new EventLog(log.toString(), MAPPER), null, MAPPER, clock, true, new MockEnvironment());
    }

    private Map<String, Object> values(SurveyEligibility s) {
        Map<String, Object> out = new TreeMap<>();
        for (int i = 0; i < VISITORS; i++) out.put("v" + i, s.count("v" + i));
        out.put("대상", s.audience(7, 5, 0, 0, LocalDate.ofInstant(NOW, KST), Set.of()));
        out.put("최근 대상", s.audience(3, 2, 14, 30, LocalDate.ofInstant(NOW, KST), Set.of("v3")));
        return out;
    }

    private List<Integer> values(PopularityIndex p) {
        p.reload();
        List<Integer> out = new ArrayList<>();
        for (String b : BRANDS) {
            int[] c = p.liveCounts(p.snapshot(), b, Set.of("baemin|1000", "baemin|2000"));
            for (int i = 0; i < 3; i++) out.add(c[i]);
        }
        return out;
    }

    /** 안내를 본 묶음(3번에 14일 쉼)은 3개월을 넘어 이어지지 않아, 원본을 지운 비교에서는 쉬는 상태를 빼고 본다. */
    private Map<String, Object> values(PmfSurveyService p, int n, boolean resting) {
        Map<String, Object> out = new TreeMap<>();
        for (int v = 0; v < VISITORS; v++) {
            var s = p.status("v" + v, "s" + v + "_" + (n - 1) / 400);
            out.put("v" + v, resting ? s : List.of(s.round() - (s.eligible() ? 1 : 0), s.state().equals("resting") ? "available" : s.state()));
        }
        return out;
    }

    private void assertSameAsOneFile(String when, SurveyEligibility s, PopularityIndex p, PmfSurveyService m, int n) {
        assertEquals(values(survey(one, false)), values(s), when + ": 설문 대상");
        assertEquals(values(popularity(one, false)), values(p), when + ": 인기 순위");
        assertEquals(values(pmf(one), n, true), values(m, n, true), when + ": PMF 설문");
    }

    // ---- 쓰기 -------------------------------------------------------------------

    private static VisitEvent event(String ts) {
        return VisitEvent.server(ts, "page_view", "v1", "s1", Map.of(), null, null);
    }

    @Test
    void writesOneFilePerKoreanDay() throws Exception {
        EventLog log = new EventLog(many.toString(), MAPPER, true);
        log.append(List.of(event("2027-01-04T23:59:59+09:00"), event("2027-01-04T15:00:00Z"), event("2027-01-04T14:59:59Z")));
        EventLogFiles f = new EventLogFiles(many);
        assertEquals(List.of("2027-01-04", "2027-01-05"), f.days());
        assertEquals(2, Files.readAllLines(f.day("2027-01-04")).size());
        assertEquals(1, Files.readAllLines(f.day("2027-01-05")).size());
        assertFalse(Files.exists(many), "옛 파일에는 더 쓰지 않는다");
        assertTrue(Files.exists(many.resolveSibling("events.jsonl.lock")), "잠금은 날짜와 관계없이 하나다");
    }

    @Test
    void switchOffKeepsOneFileUntilSplit() throws Exception {
        EventLog log = new EventLog(many.toString(), MAPPER);
        log.append(List.of(event("2027-01-04T10:00:00+09:00")));
        assertTrue(new EventLogFiles(many).days().isEmpty());
        prepareSplit();
        commitSplit();
        log.append(List.of(event("2027-01-04T11:00:00+09:00")));
        assertFalse(Files.exists(many), "나눈 뒤에 옛 파일이 다시 생기면 안 된다");
        assertEquals(List.of("2027-01-04"), new EventLogFiles(many).days());
    }

    // ---- 전환 -------------------------------------------------------------------

    /** 서버가 켜진 채로 하루 파일 쓰기, 나누기, 끝내기를 지나도 매 단계의 값이 한 파일일 때와 같다. */
    @ParameterizedTest
    @ValueSource(longs = {1, 2, 3, 4, 5})
    void runningServerCountsEveryLineOnceThroughTheSwitch(long seed) throws Exception {
        List<String> all = lines(seed, 6000);
        int a = 4000, b = 4700, c = 5300;
        append(one, all.subList(0, a));
        append(many, all.subList(0, a));
        SurveyEligibility s = survey(many, true);
        PopularityIndex p = popularity(many, true);
        PmfSurveyService m = pmf(many);
        s.warmUp();
        assertSameAsOneFile("한 파일", s, p, m, a);

        writeDaily(all.subList(a, b));                          // 새 줄은 하루 파일로
        assertSameAsOneFile("하루 파일 쓰기 시작", s, p, m, b);

        prepareSplit();
        assertSameAsOneFile("나눈 파일을 놓은 뒤, 끝내기 전", s, p, m, b);
        assertSameAsOneFile("끝내기 전에 새로 켠 서버", survey(many, true), popularity(many, true), pmf(many), b);

        commitSplit();
        assertSameAsOneFile("끝낸 뒤", s, p, m, b);
        writeDaily(all.subList(b, c));
        assertSameAsOneFile("끝낸 뒤 새 줄", s, p, m, c);
        assertSameAsOneFile("끝내기 전 스냅샷으로 새로 켠 서버", survey(many, true), popularity(many, true), pmf(many), c);
        s.saveSnapshot();
        assertSameAsOneFile("끝낸 뒤 스냅샷으로 새로 켠 서버", survey(many, true), popularity(many, true), pmf(many), c);
        assertSameAsOneFile("스냅샷 없이", survey(many, false), popularity(many, false), pmf(many), c);
    }

    private void writeDaily(List<String> lines) throws Exception {
        append(one, lines);
        for (var e : byDay(lines).entrySet()) append(new EventLogFiles(many).day(e.getKey()), e.getValue());
    }

    /** 끝내기 직전에 옛 파일에 붙어 아직 못 읽은 줄은 이름이 바뀐 파일에서 마저 읽는다. */
    @Test
    void readsTailWrittenJustBeforeCommit() throws Exception {
        List<String> all = lines(6, 3000);
        append(one, all.subList(0, 2500));
        append(many, all.subList(0, 2500));
        SurveyEligibility s = survey(many, false);
        PopularityIndex p = popularity(many, false);
        PmfSurveyService m = pmf(many);
        assertSameAsOneFile("먼저 읽음", s, p, m, 2500);
        append(one, all.subList(2500, 3000));
        append(many, all.subList(2500, 3000));
        prepareSplit();
        commitSplit();
        assertSameAsOneFile("끝낸 뒤", s, p, m, 3000);
    }

    /** 자정 무렵 어제 파일에 늦게 붙은 줄도 센다. */
    @Test
    void countsLateLinesOfYesterday() throws Exception {
        EventLogFiles f = new EventLogFiles(many);
        String line = "{\"ts\":\"%s\",\"event\":\"offer_link_click\",\"visitorId\":\"v1\"}";
        append(f.day("2026-12-28"), List.of(line.formatted("2026-12-28T23:59:58+09:00")));
        append(f.day("2026-12-29"), List.of(line.formatted("2026-12-29T00:00:01+09:00")));
        SurveyEligibility s = survey(many, false);
        assertEquals(2, s.count("v1").conversions());
        append(f.day("2026-12-28"), List.of(line.formatted("2026-12-28T23:59:59+09:00")));
        assertEquals(3, s.count("v1").conversions());
    }

    // ---- 원본 삭제 --------------------------------------------------------------

    @ParameterizedTest
    @ValueSource(longs = {11, 12, 13, 14, 15})
    void deletingRawDaysChangesNothing(long seed) throws Exception {
        List<String> all = lines(seed, 6000);
        append(one, all);
        append(many, all);
        prepareSplit();
        commitSplit();
        SurveyEligibility running = survey(many, true);
        running.warmUp();
        PopularityIndex p = popularity(many, true);
        PmfSurveyService m = pmf(many);
        assertSameAsOneFile("지우기 전", running, p, m, 6000);

        purge(all, "2026-09-29", false);                        // 표만 쓰고 멈춤
        assertEquals(values(survey(one, false)), values(survey(many, false)), "표를 쓰고 원본은 아직 있을 때");
        assertEquals(values(pmf(one), 6000, false), values(pmf(many), 6000, false), "표를 쓰고 원본은 아직 있을 때");
        assertSameAsOneFile("켜져 있던 서버", running, p, m, 6000);

        purge(all, "2026-09-29", true);
        assertEquals(values(survey(one, false)), values(running), "켜져 있던 서버는 집계를 비우지 않는다");
        for (boolean snap : new boolean[]{true, false}) {
            assertEquals(values(survey(one, false)), values(survey(many, snap)), "새로 켠 서버");
            assertEquals(values(popularity(one, false)), values(popularity(many, snap)));
        }
        assertEquals(values(pmf(one), 6000, false), values(m, 6000, false));
        assertEquals(values(pmf(one), 6000, false), values(pmf(many), 6000, false));
    }

    /** 원본을 지웠는데 표가 없거나 깨졌으면 "대상 아님"과 "셀 수 없음"으로 답한다. 이미 답한 사람에게 다시 묻지 않는다. */
    @Test
    void refusesToAnswerWithoutTheTable() throws Exception {
        List<String> all = lines(16, 6000);
        append(many, all);
        prepareSplit();
        commitSplit();
        purge(all, "2026-09-29", true);
        Path table = new EventLogFiles(many).table();
        byte[] good = Files.readAllBytes(table);
        for (byte[] bad : new byte[][]{null, "{깨짐".getBytes(), "{\"version\":1,\"through\":\"2026-09-01\",\"visitors\":{}}".getBytes()}) {
            if (bad == null) Files.delete(table); else Files.write(table, bad);
            SurveyEligibility s = survey(many, false);
            assertFalse(s.audience(1, 0, 0, 0, LocalDate.ofInstant(NOW, KST), Set.of()).ledgerOk());
            assertEquals(0, s.count("v1").days());
            assertThrows(java.io.UncheckedIOException.class, () -> pmf(many).status("v1", "s1"));
            Files.write(table, good);
            assertTrue(s.audience(1, 0, 0, 0, LocalDate.ofInstant(NOW, KST), Set.of()).ledgerOk(), "표가 돌아오면 다시 센다");
        }
    }

    /** 방문자를 지워 달라는 요청을 처리하면 지운 횟수가 오른다. 스냅샷에 남은 값이 되살아나지 않는다. */
    @Test
    void snapshotDoesNotBringBackErasedVisitor() throws Exception {
        List<String> all = lines(17, 6000);
        append(many, all);
        prepareSplit();
        commitSplit();
        purge(all, "2026-09-29", true);
        survey(many, true).warmUp();
        assertTrue(survey(many, true).count("v1").days() > 0);

        EventLogFiles f = new EventLogFiles(many);
        ObjectNode table = (ObjectNode) MAPPER.readTree(Files.readAllBytes(f.table()));
        ((ObjectNode) table.get("visitors")).remove("v1");
        Files.writeString(f.whole().getParent().resolveSibling("erased.json"), "{\"count\":1}");
        Files.write(f.table(), MAPPER.writeValueAsBytes(table));
        for (String d : f.beforeDays()) {
            Files.write(f.before(d), Files.readAllLines(f.before(d)).stream().filter(l -> !l.contains("\"v1\"")).toList());
        }
        assertEquals(0, survey(many, true).count("v1").days());
        assertTrue(survey(many, true).count("v2").days() > 0);
    }

    /** 운영 도구가 만든 표(계약 파일)와 그 뒤 원본으로 낸 판정이, 원본 전체로 낸 판정과 같다. */
    @Test
    void readsTheTableTheOpsToolWrites() throws Exception {
        JsonNode contract;
        try (var in = getClass().getResourceAsStream("/contracts/visitor-table-case.json")) {
            contract = MAPPER.readTree(in);
        }
        EventLogFiles all = new EventLogFiles(one), rest = new EventLogFiles(many);
        String through = contract.path("table").path("through").asString();
        for (Map.Entry<String, JsonNode> day : contract.path("days").properties()) {
            List<String> lines = new ArrayList<>();
            for (JsonNode e : day.getValue()) lines.add(e.toString());
            append(all.day(day.getKey()), lines);
            append(rest.day(day.getKey()), lines);          // through까지의 원본이 남아 있어도 두 번 세지 않는다
        }
        Files.write(rest.table(), MAPPER.writeValueAsBytes(contract.path("table")));
        SurveyEligibility want = survey(one, false), got = survey(many, false);
        for (String v : List.of("v_a", "v_b", "v_c", "v_d", "v_dev", "v_bot", "v_new")) {
            assertEquals(want.count(v), got.count(v), v);
            assertEquals(pmf(one).status(v, "s_" + v), pmf(many).status(v, "s_" + v), v);
        }
        assertEquals(new SurveyEligibility.Counts(2, 4, true, false, "2026-11-10", "2026-11-12"), got.count("v_a"));
        assertTrue(got.count("v_dev").dev());
        assertEquals("dismissed", pmf(many).status("v_c", "s_v_c").state());
        assertEquals(2, pmf(many).status("v_b", "s_v_b").round());
        for (String d : List.of("2026-11-10", "2026-11-11")) if (d.compareTo(through) <= 0) Files.delete(rest.day(d));
        assertEquals(want.count("v_a"), survey(many, false).count("v_a"));
    }
}
