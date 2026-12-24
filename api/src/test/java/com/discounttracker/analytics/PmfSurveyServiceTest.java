package com.discounttracker.analytics;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.env.MockEnvironment;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import java.nio.file.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.*;

class PmfSurveyServiceTest {
    @TempDir Path dir;
    final Instant now = Instant.parse("2026-11-04T06:00:00Z");
    final ObjectMapper mapper = JsonMapper.builder().build();
    EventLog log;
    AnalyticsEventService events;
    PmfSurveyService service;
    @BeforeEach void setup() {
        log = new EventLog(dir.resolve("events.jsonl").toString(), mapper);
        events = mock(AnalyticsEventService.class);
        doAnswer(a -> { log.append(a.getArgument(0)); return null; }).when(events).append(anyList());
        service = create(true);
    }
    PmfSurveyService create(boolean enabled) { return at(now, enabled); }
    PmfSurveyService at(Instant t) { return at(t, true); }
    PmfSurveyService at(Instant t, boolean enabled) { return new PmfSurveyService(log, events, mapper, Clock.fixed(t, ZoneOffset.UTC), enabled, new MockEnvironment()); }
    void event(String visitor, String session, String type, Instant at, Boolean dev, String bot, Map<String,String> props) {
        raw(visitor, session, type, at.toString(), dev, bot, props);
    }
    void raw(String visitor, String session, String type, String ts, Boolean dev, String bot, Map<String,String> props) {
        log.append(List.of(new VisitEvent(ts, type, visitor, session, null, null, null, null, null, null,
                props, null, null, dev, null, UUID.randomUUID().toString(), bot)));
    }
    void seed() { event("v", "old", "offer_link_click", now.minusSeconds(3600), null, null, Map.of()); event("v", "new", "page_view", now.minusSeconds(60), null, null, Map.of()); }
    /** t 시점에 핵심 행동(1시간 전)과 새 세션(1분 전)을 둔다. 세션 이름은 s로 구분한다. */
    void visit(Instant t, String s) {
        event("v", "c" + s, "offer_link_click", t.minusSeconds(3600), null, null, Map.of());
        event("v", "n" + s, "page_view", t.minusSeconds(60), null, null, Map.of());
    }
    /** round가 없는 옛 응답 줄. */
    void legacyAnswer(Instant at) {
        event("v", "old", "survey_answer", at, null, null, Map.of("surveyId", PmfSurveyService.ID, "rewarded", "false", "choice", "very_disappointed"));
    }
    void assigned(String session, Instant at) {
        event("v", session, "survey_interaction", at, null, null, Map.of("surveyId", PmfSurveyService.ID, "action", "assigned"));
    }
    List<JsonNode> lines(String event) throws Exception {
        List<JsonNode> out = new ArrayList<>();
        for (String l : Files.readAllLines(log.path())) { JsonNode n = mapper.readTree(l); if (event.equals(n.path("event").asString(""))) out.add(n); }
        return out;
    }
    String ok(PmfSurveyService s, String session) { return s.finish("v", session, PmfSurveyService.ID, false, "very_disappointed", Map.of(), null, null); }

    @Test void requiresCoreThenDifferentObservedSession() {
        event("v", "old", "offer_link_click", now.minusSeconds(3600), null, null, Map.of());
        assertFalse(service.status("v", "old").eligible());
        assertFalse(service.status("v", "new").eligible());
        event("v", "new", "page_view", now.minusSeconds(60), null, null, Map.of());
        assertTrue(service.status("v", "new").eligible());
    }
    @Test void fourteenDayBoundaryAndSessionOrder() {
        event("v", "old", "banner_click", now.minus(Duration.ofDays(14)), null, null, Map.of());
        event("v", "new", "page_view", now.minusSeconds(60), null, null, Map.of());
        assertTrue(service.status("v", "new").eligible());
        event("expired", "old", "offer_link_click", now.minus(Duration.ofDays(14)).minusSeconds(1), null, null, Map.of());
        event("expired", "new", "page_view", now, null, null, Map.of());
        assertFalse(service.status("expired", "new").eligible());
        event("v", "parallel", "page_view", now.minus(Duration.ofDays(15)), null, null, Map.of());
        event("v", "parallel", "page_view", now, null, null, Map.of());
        assertFalse(service.status("v", "parallel").eligible());
    }
    @Test void rejectsDevAndBotEvenWithEarlierValidHistory() {
        seed(); event("v", "new", "page_view", now, true, null, Map.of());
        assertFalse(service.status("v", "new").eligible());
        event("bot", "old", "offer_link_click", now.minusSeconds(3600), null, "googlebot", Map.of());
        event("bot", "new", "page_view", now, null, null, Map.of());
        assertFalse(service.status("bot", "new").eligible());
    }
    @Test void preservesLegacyParticipationAndCompletesWithoutReward() {
        seed(); event("v", "old", "survey_answer", now.minusSeconds(600), null, null, Map.of("rewarded", "true"));
        assertTrue(service.status("v", "new").eligible());
        assertEquals("ok", service.finish("v", "new", PmfSurveyService.ID, false, "very_disappointed", Map.of(), null, null));
        assertEquals("answered", service.finish("v", "new", PmfSurveyService.ID, false, "very_disappointed", Map.of(), null, null));
        assertEquals("answered", create(true).status("v", "new").state());
    }
    @Test void savesFollowUpOnlyForTheOriginalAnswerSessionAndOnlyOnce() throws Exception {
        seed();
        String surveyId = PmfSurveyService.ID;
        String choice = "very_disappointed";
        var answers = Map.of("benefit", "save_money");
        assertEquals("not_eligible", service.followUp("v", "new", surveyId, choice, answers, null, null));
        assertEquals("ok", service.finish("v", "new", surveyId, false, choice, Map.of(), null, null));
        assertEquals("not_eligible", service.followUp("v", "old", surveyId, choice, answers, null, null));
        assertEquals("not_eligible", service.followUp("v", "new", surveyId, "not_disappointed", answers, null, null));
        assertEquals("not_eligible", create(true).followUp("v", "new", surveyId, choice, answers, null, 2));
        assertEquals("ok", create(true).followUp("v", "new", surveyId, choice, answers, null, null));
        assertEquals("followup_saved", create(true).followUp("v", "new", surveyId, choice, answers, null, null));
        assertEquals(1, Files.readAllLines(log.path()).stream().filter(line -> line.contains("survey_followup_answer")).count());
        assertEquals("1", lines("survey_followup_answer").get(0).path("props").path("round").asString(""));
        assertEquals("answered", create(true).status("v", "new").state());
    }
    @Test void dismissSurvivesRestartAndDoesNotWriteAnswer() throws Exception {
        seed();
        assertEquals("ok", service.finish("v", "new", PmfSurveyService.ID, true, null, null, null, null));
        assertEquals("dismissed", create(true).status("v", "new").state());
        assertFalse(Files.readString(log.path()).contains("survey_answer"));
    }
    @Test void failureIsNotReportedAsCompletion() {
        seed(); doThrow(new IllegalStateException("disk full")).when(events).append(anyList());
        assertThrows(IllegalStateException.class, () -> service.finish("v", "new", PmfSurveyService.ID, true, null, null, null, null));
        assertTrue(service.status("v", "new").eligible());
    }
    @Test void sanitizesOtherAndValidatesAllOptions() throws Exception {
        seed();
        assertTrue(PmfSurveyService.validAnswers("very_disappointed", Map.of("benefit", "other", "benefit_text", "  ")));
        assertTrue(PmfSurveyService.validAnswers("very_disappointed", Map.of("benefit", "other")));
        assertFalse(PmfSurveyService.validAnswers("save_money", Map.of()));
        assertFalse(PmfSurveyService.validAnswers("very_disappointed", Map.of("benefit", "made_up")));
        assertEquals("ok", service.finish("v", "new", PmfSurveyService.ID, false, "very_disappointed",
                Map.of("benefit", "other", "benefit_text", "contact@example.com"), null, null));
        assertFalse(Files.readString(log.path()).contains("contact@example.com"));
    }
    @Test void disabledSurveyAndLocalBypassDoNotLeakIntoProduction() {
        seed(); assertFalse(create(false).status("v", "new").eligible());
        assertEquals(0, create(false).status("v", "new").round());
        assertEquals("closed", create(false).status("v", "new").state());
        event("pmf_demo_x", "old", "banner_click", now.minusSeconds(3600), true, null, Map.of());
        event("pmf_demo_x", "new", "page_view", now, true, null, Map.of());
        assertFalse(service.status("pmf_demo_x", "new").eligible());
    }
    @Test void truncatedLedgerResetsCachedState() throws Exception {
        seed(); assertTrue(service.status("v", "new").eligible());
        Files.writeString(log.path(), "null\n{}");
        assertFalse(service.status("v", "new").eligible());
    }

    // ---- 회차(#555) ----

    @Test void waitsEightWeeksAfterAnswerEvenWithNewActivity() {
        legacyAnswer(now);
        Instant almost = now.plus(Duration.ofDays(56)).minusSeconds(3600);
        visit(almost, "1");
        var s = at(almost).status("v", "n1");
        assertFalse(s.eligible());
        assertEquals("answered", s.state());
        assertEquals(1, s.round());
    }
    @Test void asksAgainAfterEightWeeksAsRoundTwoAndLegacyLineCountsAsRoundOne() throws Exception {
        legacyAnswer(now);
        Instant later = now.plus(Duration.ofDays(56));
        visit(later, "1");
        var s = at(later).status("v", "n1");
        assertTrue(s.eligible());
        assertEquals("available", s.state());
        assertEquals(2, s.round());
        assertEquals("ok", ok(at(later), "n1"));
        JsonNode line = lines("survey_answer").get(1);
        assertEquals("2", line.path("props").path("round").asString(""));
        assertTrue(line.path("ts").asString("").endsWith("+09:00"), line.path("ts").asString(""));
    }
    @Test void roundTwoNeedsCoreActionAfterTheLastAnswer() {
        legacyAnswer(now);
        Instant later = now.plus(Duration.ofDays(56));
        // 핵심 행동은 응답 앞(14일 안)에 있고 새 세션만 8주 뒤에 있다.
        event("v", "c1", "offer_link_click", now.minusSeconds(10), null, null, Map.of());
        event("v", "n1", "page_view", later.minusSeconds(60), null, null, Map.of());
        assertFalse(at(later).status("v", "n1").eligible());
    }
    @Test void dismissIsForeverEvenAfterRoundTwo() {
        legacyAnswer(now);
        Instant later = now.plus(Duration.ofDays(56));
        visit(later, "1");
        assertEquals("ok", at(later).finish("v", "n1", PmfSurveyService.ID, true, null, null, null, null));
        assertEquals("2", lastRound("survey_closed"));
        var s = at(later.plus(Duration.ofDays(200))).status("v", "n1");
        assertFalse(s.eligible());
        assertEquals("dismissed", s.state());
        assertEquals("dismissed", at(later).finish("v", "n1", PmfSurveyService.ID, false, "very_disappointed", Map.of(), null, null));
    }
    String lastRound(String event) {
        try { var l = lines(event); return l.get(l.size() - 1).path("props").path("round").asString(""); } catch (Exception e) { throw new RuntimeException(e); }
    }
    @Test void sameRoundTwiceAndStaleRoundAreRejected() throws Exception {
        legacyAnswer(now);
        Instant later = now.plus(Duration.ofDays(56));
        visit(later, "1");
        assertEquals("answered", at(later).finish("v", "n1", PmfSurveyService.ID, false, "very_disappointed", Map.of(), null, 1));
        assertEquals("ok", at(later).finish("v", "n1", PmfSurveyService.ID, false, "very_disappointed", Map.of(), null, 2));
        assertEquals("answered", at(later).finish("v", "n1", PmfSurveyService.ID, false, "very_disappointed", Map.of(), null, 2));
        assertEquals("answered", ok(at(later), "n1"));
        assertEquals(1, lines("survey_answer").stream().filter(n -> "2".equals(n.path("props").path("round").asString(""))).count());
    }
    @Test void missingRoundIsStoredAsExpectedRoundForAnswerCloseAndFollowUp() throws Exception {
        seed();
        assertEquals("ok", ok(service, "new"));
        assertEquals("1", lastRound("survey_answer"));
        assertEquals("ok", service.followUp("v", "new", PmfSurveyService.ID, "very_disappointed", Map.of("benefit", "save_money"), null, 1));
        event("w", "old", "offer_link_click", now.minusSeconds(3600), null, null, Map.of());
        event("w", "new", "page_view", now.minusSeconds(60), null, null, Map.of());
        assertEquals("ok", service.finish("w", "new", PmfSurveyService.ID, true, null, null, null, null));
        assertEquals("1", lastRound("survey_closed"));
    }
    @Test void brokenRoundValueCountsAsRoundOne() {
        seed();
        event("v", "old", "survey_answer", now.minusSeconds(600), null, null, Map.of("surveyId", PmfSurveyService.ID, "round", "x", "choice", "very_disappointed"));
        var s = service.status("v", "new");
        assertFalse(s.eligible());
        assertEquals("answered", s.state());
        assertEquals(1, s.round());
    }
    @Test void highestRoundWinsAndLaterRoundWaitsFromItsOwnAnswer() {
        event("v", "old", "survey_answer", now.minus(Duration.ofDays(60)), null, null, Map.of("surveyId", PmfSurveyService.ID, "round", "1"));
        event("v", "old", "survey_answer", now.minus(Duration.ofDays(5)), null, null, Map.of("surveyId", PmfSurveyService.ID, "round", "2"));
        visit(now, "1");
        var s = service.status("v", "n1");
        assertFalse(s.eligible());
        assertEquals(2, s.round());
    }
    @Test void restsAfterThreeShownSessionsAndResumesAfterFourteenDays() {
        event("v", "old", "offer_link_click", now.minusSeconds(7200), null, null, Map.of());
        assigned("s1", now.minusSeconds(5400)); assigned("s2", now.minusSeconds(4800)); assigned("s3", now.minusSeconds(3600));
        assertTrue(service.status("v", "s3").eligible(), "3번째 세션 새로고침은 계속 보인다");
        event("v", "s4", "page_view", now.minusSeconds(60), null, null, Map.of());
        var s = service.status("v", "s4");
        assertFalse(s.eligible());
        assertEquals("resting", s.state());
        assertEquals(0, s.round());
        Instant later = now.plus(Duration.ofDays(14));
        event("v", "c2", "offer_link_click", later.minusSeconds(3600), null, null, Map.of());
        event("v", "s5", "page_view", later.minusSeconds(60), null, null, Map.of());
        var after = at(later).status("v", "s5");
        assertTrue(after.eligible());
        assertEquals("available", after.state());
        assertEquals(1, after.round());
    }
    @Test void shownCountStartsOverAfterAnAnswer() {
        assigned("s1", now.minus(Duration.ofDays(3))); assigned("s2", now.minus(Duration.ofDays(3))); assigned("s3", now.minus(Duration.ofDays(3)));
        legacyAnswer(now.minus(Duration.ofDays(2)));
        Instant later = now.plus(Duration.ofDays(60));
        visit(later, "1");
        assertTrue(at(later).status("v", "n1").eligible());
    }
    @Test void mixedZAndOffsetLinesGiveTheSameBoundaries() {
        ZoneOffset kst = ZoneOffset.ofHours(9);
        String fourteen = OffsetDateTime.ofInstant(now.minus(Duration.ofDays(14)), kst).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME);
        raw("v", "old", "banner_click", fourteen, null, null, Map.of());
        raw("v", "new", "page_view", now.minusSeconds(60).toString(), null, null, Map.of());
        raw("z", "old", "banner_click", now.minus(Duration.ofDays(14)).toString(), null, null, Map.of());
        raw("z", "new", "page_view", now.minusSeconds(60).toString(), null, null, Map.of());
        assertTrue(service.status("v", "new").eligible());
        assertTrue(service.status("z", "new").eligible());
        // 56일 경계: +09:00 응답 줄이 1초 모자라면 아직, 딱이면 대상.
        for (String id : List.of("a", "b")) {
            Instant answeredAt = id.equals("a") ? now.minus(Duration.ofDays(56)) : now.minus(Duration.ofDays(56)).plusSeconds(1);
            raw(id, "old", "survey_answer", OffsetDateTime.ofInstant(answeredAt, kst).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME), null, null,
                    Map.of("surveyId", PmfSurveyService.ID));
            raw(id, "c", "offer_link_click", now.minusSeconds(3600).toString(), null, null, Map.of());
            raw(id, "n", "page_view", now.minusSeconds(60).toString(), null, null, Map.of());
        }
        assertTrue(service.status("a", "n").eligible());
        assertFalse(service.status("b", "n").eligible());
    }
    @Test void newLinesCarryKstOffset() throws Exception {
        seed();
        assertEquals("ok", ok(service, "new"));
        assertEquals("2026-11-04T15:00:00+09:00", lines("survey_answer").get(0).path("ts").asString(""));
    }
}
