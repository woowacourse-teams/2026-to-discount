package com.discounttracker.analytics;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = "discount.event-log-path=build/tmp/test-events.jsonl")
class EventControllerTest {

    @Autowired MockMvc mvc;

    @Value("${discount.event-log-path}")
    String logPath;

    private String batch(String body) {
        return "[" + body + "]";
    }

    @Test
    void acceptsShareFunnelAndPreservesClickAttributionBeyondOldPropertyLimit() throws Exception {
        var mapper = new tools.jackson.databind.ObjectMapper();
        var payload = new java.util.ArrayList<java.util.Map<String, Object>>();
        String shareId = "share-" + UUID.randomUUID();
        for (String name : java.util.List.of("offer_share_click", "offer_share_result",
                "offer_share_landing", "offer_share_target_view", "offer_link_click")) {
            var props = new java.util.LinkedHashMap<String, String>();
            // 기존 혜택 및 필터 속성 뒤에 와도 연결 정보가 잘리지 않아야 한다.
            for (int i = 0; i < 28; i++) props.put("existing" + i, "value" + i);
            props.put("shareId", shareId);
            props.put("landingId", "landing");
            props.put("sharedOfferKey", "v1_" + "a".repeat(64));
            props.put("selectionRelation", "same_brand_other_offer");
            props.put("targetStatus", "available");
            props.put("fMinAmount", "5000");
            payload.add(java.util.Map.of("event", name, "visitorId", "v_share", "props", props));
        }
        mvc.perform(post("/api/events").contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(payload)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accepted").value(5));
        var records = Files.readAllLines(Path.of(logPath)).stream()
                .map(mapper::readTree)
                .filter(row -> shareId.equals(row.path("props").path("shareId").asString()))
                .toList();
        org.junit.jupiter.api.Assertions.assertEquals(5, records.size());
        for (var row : records) {
            org.junit.jupiter.api.Assertions.assertEquals("same_brand_other_offer", row.path("props").path("selectionRelation").asString());
            org.junit.jupiter.api.Assertions.assertEquals("5000", row.path("props").path("fMinAmount").asString());
        }
    }

    @Test
    void acceptsSurveyInteraction() throws Exception {
        mvc.perform(post("/api/events").contentType(MediaType.APPLICATION_JSON)
                        .content(batch("""
                            {"event":"survey_interaction","visitorId":"v_pmf_flow","sessionId":"s_pmf_flow",
                             "props":{"surveyId":"pmf-2026-11","action":"option_selected","question":"benefit","step":"2","value":"other"}}
                            """)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.accepted").value(1));
        assertTrue(Files.readString(Path.of(logPath)).contains("option_selected"));
    }

    @Test
    void acceptsKnownEvent() throws Exception {
        mvc.perform(post("/api/events").contentType(MediaType.APPLICATION_JSON)
                        .content(batch("""
                            {"event":"page_view","visitorId":"v_1","sessionId":"s_1",
                             "visitCount":1,"path":"/","device":"mobile"}
                            """)))
           .andExpect(status().isOk())
           .andExpect(jsonPath("$.accepted").value(1));
    }

    @Test
    void acceptsReportEventsAndDropsRetiredBellClick() throws Exception {
        // 상단 종 버튼은 2026-10-19 제보 버튼으로 바뀌어 push_setting_clicked는 더 받지 않는다.
        mvc.perform(post("/api/events").contentType(MediaType.APPLICATION_JSON)
                        .content("""
                            [
                              {"event":"report_open","visitorId":"v_report","sessionId":"s_report"},
                              {"event":"report_tip_closed","visitorId":"v_report","sessionId":"s_report",
                               "props":{"reason":"close_button"}},
                              {"event":"push_setting_clicked","visitorId":"v_report","sessionId":"s_report"}
                            ]
                            """))
           .andExpect(status().isOk())
           .andExpect(jsonPath("$.accepted").value(2));
    }

    @Test
    void acceptsPushSubscriptionEventsWithSource() throws Exception {
        mvc.perform(post("/api/events").contentType(MediaType.APPLICATION_JSON)
                        .content("""
                            [
                              {"event":"push_subscription_enabled","visitorId":"v_push_on",
                               "sessionId":"s_push","props":{"source":"header"}},
                              {"event":"push_subscription_disabled","visitorId":"v_push_off",
                               "sessionId":"s_push","props":{"source":"prompt"}},
                              {"event":"push_permission_denied","visitorId":"v_push_denied",
                               "sessionId":"s_push","props":{"source":"header"}},
                              {"event":"push_enable_failed","visitorId":"v_push_failed",
                               "sessionId":"s_push","props":{"source":"prompt","reason":"save","status":"503"}}
                            ]
                            """))
           .andExpect(status().isOk())
           .andExpect(jsonPath("$.accepted").value(4));

        String logged = Files.readString(Path.of(logPath));
        assertTrue(logged.contains("\"event\":\"push_subscription_enabled\""));
        assertTrue(logged.contains("\"event\":\"push_subscription_disabled\""));
        assertTrue(logged.contains("\"event\":\"push_permission_denied\""));
        assertTrue(logged.contains("\"event\":\"push_enable_failed\""));
        assertTrue(logged.contains("\"reason\":\"save\""));
        assertTrue(logged.contains("\"source\":\"header\""));
        assertTrue(logged.contains("\"source\":\"prompt\""));
    }

    @Test
    void acceptsPushPromptFunnelEvents() throws Exception {
        mvc.perform(post("/api/events").contentType(MediaType.APPLICATION_JSON)
                        .content("""
                            [
                              {"event":"push_prompt_viewed","visitorId":"v_prompt","props":{"source":"offer"}},
                              {"event":"push_prompt_enable_clicked","visitorId":"v_prompt","props":{"source":"offer"}},
                              {"event":"push_prompt_closed","visitorId":"v_prompt","props":{"source":"offer","reason":"escape"}}
                            ]
                            """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accepted").value(3));
        String logged = Files.readString(Path.of(logPath));
        assertTrue(logged.contains("\"event\":\"push_prompt_viewed\""));
        assertTrue(logged.contains("\"event\":\"push_prompt_enable_clicked\""));
        assertTrue(logged.contains("\"event\":\"push_prompt_closed\""));
        assertTrue(logged.contains("\"reason\":\"escape\""));
    }

    @Test
    void acceptsBrandImpressionWithApprovedPropertiesAndContext() throws Exception {
        mvc.perform(post("/api/events").contentType(MediaType.APPLICATION_JSON)
                        .content(batch("""
                            {"event":"brand_impression","visitorId":"v_impression",
                             "sessionId":"s_impression","visitCount":2,"path":"/",
                             "device":"mobile","viewport":"390x844","variant":"b",
                             "props":{"brand":"교촌치킨","position":"4",
                             "platforms":"baemin+ddangyo+yogiyo","category":"chicken",
                             "fCategory":"all","fPlatforms":"4","fSearch":"false",
                             "fSort":"discount_desc"}}
                            """)))
           .andExpect(status().isOk())
           .andExpect(jsonPath("$.accepted").value(1));

        String loggedEvent = Files.readString(Path.of(logPath)).lines()
                .filter(line -> line.contains("\"visitorId\":\"v_impression\""))
                .reduce((first, second) -> second)
                .orElseThrow();
        assertTrue(loggedEvent.contains("\"event\":\"brand_impression\""));
        assertTrue(loggedEvent.contains("\"brand\":\"교촌치킨\""));
        assertTrue(loggedEvent.contains("\"position\":\"4\""));
        assertTrue(loggedEvent.contains("\"platforms\":\"baemin+ddangyo+yogiyo\""));
        assertTrue(loggedEvent.contains("\"category\":\"chicken\""));
        assertTrue(loggedEvent.contains("\"fCategory\":\"all\""));
        assertTrue(loggedEvent.contains("\"fPlatforms\":\"4\""));
        assertTrue(loggedEvent.contains("\"fSearch\":\"false\""));
        assertTrue(loggedEvent.contains("\"fSort\":\"discount_desc\""));
        assertTrue(loggedEvent.contains("\"variant\":\"b\""));
    }

    @Test
    void acceptsBrandSearchSubmittedWithMaskedQuery() throws Exception {
        mvc.perform(post("/api/events").contentType(MediaType.APPLICATION_JSON)
                        .content(batch("""
                            {"event":"brand_search_submitted","visitorId":"v_search",
                             "sessionId":"s_search","props":{"inputLength":"4",
                             "resultCount":"2","submitMethod":"enter","fSearch":"true",
                             "query":"뿌링클 010-1234-5678","results":"bhc","unexpected":"raw","home":"coupon","entryFrom":"resume"}}
                            """)))
           .andExpect(status().isOk())
           .andExpect(jsonPath("$.accepted").value(1));

        String loggedEvent = Files.readString(Path.of(logPath)).lines()
                .filter(line -> line.contains("\"visitorId\":\"v_search\""))
                .reduce((first, second) -> second)
                .orElseThrow();
        assertTrue(loggedEvent.contains("\"inputLength\":\"4\""));
        assertTrue(loggedEvent.contains("\"resultCount\":\"2\""));
        assertTrue(loggedEvent.contains("\"submitMethod\":\"enter\""));
        assertTrue(loggedEvent.contains("\"fSearch\":\"true\""));
        assertTrue(loggedEvent.contains("\"home\":\"coupon\"")); // 메인 화면 A/B 안은 검색에서도 남는다
        assertTrue(loggedEvent.contains("\"entryFrom\":\"resume\"")); // 유입 경로(?from=, #221)도 검색에서 남는다
        // 검색어는 남기되 전화번호 같은 긴 숫자열은 가린다(2026-10-08 사용자: 검색어 원문 수집)
        // 줄 전체가 아니라 query 값만 본다. 줄의 다른 값에 1234가 우연히 들어도 시험이 깨지면 안 된다(#624).
        var row = new tools.jackson.databind.ObjectMapper().readTree(loggedEvent);
        String query = row.path("props").path("query").asString();
        org.junit.jupiter.api.Assertions.assertEquals("뿌링클 #", query);
        assertFalse(query.contains("1234"));
        assertFalse(query.matches(".*\\d{4,}.*"));
        assertTrue(loggedEvent.contains("\"results\":\"bhc\""));
        assertFalse(row.path("props").has("unexpected"));
    }

    @Test
    void searchQueryCheckIgnoresDigitsInOtherLoggedFields() throws Exception {
        mvc.perform(post("/api/events").contentType(MediaType.APPLICATION_JSON)
                        .content(batch("""
                            {"event":"brand_search_submitted","visitorId":"v_search_other",
                             "sessionId":"s_1234","props":{"query":"뿌링클 010-1234-5678","results":"bhc1234"}}
                            """)))
           .andExpect(status().isOk())
           .andExpect(jsonPath("$.accepted").value(1));

        String loggedEvent = Files.readString(Path.of(logPath)).lines()
                .filter(line -> line.contains("\"visitorId\":\"v_search_other\""))
                .reduce((first, second) -> second)
                .orElseThrow();
        // 양성 신호: 다른 칸의 1234는 기록에 실제로 남는다. 그래도 query 검사는 통과해야 한다.
        assertTrue(loggedEvent.contains("\"sessionId\":\"s_1234\""));
        assertTrue(loggedEvent.contains("\"results\":\"bhc1234\""));
        assertTrue(loggedEvent.contains("1234"));
        var row = new tools.jackson.databind.ObjectMapper().readTree(loggedEvent);
        String query = row.path("props").path("query").asString();
        org.junit.jupiter.api.Assertions.assertEquals("뿌링클 #", query);
        assertFalse(query.contains("1234"));
    }

    @Test
    void recordsExperimentVariantAndRejectsJunk() throws Exception {
        mvc.perform(post("/api/events").contentType(MediaType.APPLICATION_JSON)
                        .content(batch("""
                            {"event":"page_view","visitorId":"v_var","sessionId":"s_var",
                             "visitCount":1,"path":"/","device":"mobile","variant":"b"}
                            """)))
           .andExpect(status().isOk());

        // 갈래를 못 남기면 A/B를 나눠도 나중에 가를 수가 없다.
        assertTrue(Files.readString(Path.of(logPath)).contains("\"variant\":\"b\""));

        mvc.perform(post("/api/events").contentType(MediaType.APPLICATION_JSON)
                        .content(batch("""
                            {"event":"page_view","visitorId":"v_junk","sessionId":"s_junk",
                             "visitCount":1,"path":"/","device":"mobile",
                             "variant":"<script>alert(1)</script>"}
                            """)))
           .andExpect(status().isOk());

        // 자유 문자열로 열어두면 무엇이 진짜 갈래인지 알 수 없게 된다.
        assertFalse(Files.readString(Path.of(logPath)).contains("<script>"));
    }

    @Test
    void preservesValidClientEventIdAcrossRepeatedRequests() throws Exception {
        String eventId = UUID.randomUUID().toString();
        String body = batch("""
                {"event":"page_view","visitorId":"v_stable","sessionId":"s_stable",
                 "visitCount":1,"path":"/","device":"mobile","eventId":"%s"}
                """.formatted(eventId));

        mvc.perform(post("/api/events").contentType(MediaType.APPLICATION_JSON).content(body))
           .andExpect(status().isOk())
           .andExpect(jsonPath("$.accepted").value(1));
        mvc.perform(post("/api/events").contentType(MediaType.APPLICATION_JSON).content(body))
           .andExpect(status().isOk())
           .andExpect(jsonPath("$.accepted").value(1));

        String logged = Files.readString(Path.of(logPath));
        String serializedId = "\"eventId\":\"" + eventId + "\"";
        assertTrue(logged.indexOf(serializedId) != logged.lastIndexOf(serializedId));
    }

    @Test
    void invalidClientEventIdFallsBackToServerUuid() throws Exception {
        mvc.perform(post("/api/events").contentType(MediaType.APPLICATION_JSON)
                        .content(batch("""
                            {"event":"page_view","visitorId":"v_invalid_event_id",
                             "sessionId":"s_1","eventId":"not-a-uuid"}
                            """)))
           .andExpect(status().isOk())
           .andExpect(jsonPath("$.accepted").value(1));

        String loggedEvent = Files.readString(Path.of(logPath)).lines()
                .filter(line -> line.contains("\"visitorId\":\"v_invalid_event_id\""))
                .reduce((first, second) -> second)
                .orElseThrow();
        assertTrue(loggedEvent.matches(".*\"eventId\":\"[0-9a-f-]{36}\".*"));
        assertFalse(loggedEvent.contains("not-a-uuid"));
    }

    @Test
    void dropsUnknownEventName() throws Exception {
        // 화이트리스트에 없는 이름으로 로그를 채우지 못하게 한다.
        mvc.perform(post("/api/events").contentType(MediaType.APPLICATION_JSON)
                        .content(batch("""
                            {"event":"arbitrary_junk","visitorId":"v_1"}
                            """)))
           .andExpect(status().isOk())
           .andExpect(jsonPath("$.accepted").value(0));
    }

    @Test
    void emptyBatchIsAccepted() throws Exception {
        mvc.perform(post("/api/events").contentType(MediaType.APPLICATION_JSON).content("[]"))
           .andExpect(status().isOk())
           .andExpect(jsonPath("$.accepted").value(0));
    }

    @Test
    void acceptsTextPlainBecauseSendBeaconCannotPreflight() throws Exception {
        // 이탈 시점(체류 시간)은 sendBeacon으로 오는데, 비콘은 CORS 프리플라이트를
        // 못 해서 application/json이면 조용히 유실된다. text/plain을 못 받으면
        // 체류 데이터가 통째로 사라지므로 이 계약을 테스트로 고정한다.
        mvc.perform(post("/api/events").contentType(MediaType.TEXT_PLAIN)
                        .content(batch("""
                            {"event":"page_exit","visitorId":"v_1","sessionId":"s_1",
                             "visitCount":1,"path":"/","device":"mobile","dwellMs":4200}
                            """)))
           .andExpect(status().isOk())
           .andExpect(jsonPath("$.accepted").value(1));
    }

    @Test
    void devFlagPassesThroughToLog() throws Exception {
        // ?dev=1로 켠 테스트 트래픽은 dev:true로 남아야 집계에서 걸러낼 수 있다.
        mvc.perform(post("/api/events").contentType(MediaType.APPLICATION_JSON)
                        .content(batch("""
                            {"event":"page_view","visitorId":"v_dev","sessionId":"s_dev",
                             "visitCount":1,"path":"/","device":"mobile","dev":true}
                            """)))
           .andExpect(status().isOk())
           .andExpect(jsonPath("$.accepted").value(1));

        String logged = Files.readString(Path.of(logPath));
        assertTrue(logged.contains("\"visitorId\":\"v_dev\""));
        assertTrue(logged.contains("\"dev\":true"));
        assertTrue(logged.matches("(?s).*\"eventId\":\"[0-9a-f-]{36}\".*"));
    }

    @Test
    void malformedBodyIsIgnoredNotAnError() throws Exception {
        mvc.perform(post("/api/events").contentType(MediaType.TEXT_PLAIN).content("not json{{"))
           .andExpect(status().isOk())
           .andExpect(jsonPath("$.accepted").value(0));
    }
    @Test
    void rejectsOversizedBody() throws Exception {
        mvc.perform(post("/api/events").contentType(MediaType.APPLICATION_JSON)
                        .content("[" + "{\"event\":\"page_view\"},".repeat(200_000) + "{}]"))
                .andExpect(status().isPayloadTooLarge());
    }
}
