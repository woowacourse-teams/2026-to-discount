package com.discounttracker.web;

import com.discounttracker.history.HistoryRepository;
import com.discounttracker.history.HistoryResponse;
import com.discounttracker.history.OfferHistory;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 계약(#582): 컨트롤러가 캐시를 거쳐 낸 /api/history, /api/brands/{brand}/history 본문이
 * 고치기 전 방식(요청마다 브랜드별 HistoryResponse.of를 TreeMap에 담음)을 앱 JsonMapper로 직렬화한 것과 글자까지 같다.
 * 다른 range나 다른 묶음을 넘기는 배선 실수를 잡는다.
 *
 * <p>BrandControllerTest가 태우는 src/main의 history.json은 비어 있어(빈 본문끼리 비교가 된다) 따로 픽스처와 고정 시계를 쓴다.
 */
@SpringBootTest(properties = "discount.history-path=classpath:history-contract.json")
@AutoConfigureMockMvc
@Import(HistoryBodyContractTest.FixedClock.class)
class HistoryBodyContractTest {

    @TestConfiguration
    static class FixedClock {
        @Bean @Primary
        Clock fixedClock() { return Clock.fixed(Instant.parse("2026-10-09T03:00:00Z"), ZoneId.of("Asia/Seoul")); }
    }

    @Autowired MockMvc mvc;
    @Autowired HistoryRepository historyRepository;
    @Autowired Clock clock;
    @Autowired JsonMapper jsonMapper;

    @Test
    void bodyEqualsUncachedComputation() throws Exception {
        OfferHistory h = historyRepository.current();
        assertEquals(List.of("청년분식", "청년피자"), List.copyOf(new TreeSet<>(h.brands())), "픽스처가 읽혀야 비교가 뜻이 있다");
        LocalDate today = LocalDate.now(clock);
        assertEquals(LocalDate.parse("2026-10-09"), today);
        String previous = null;
        for (String range : List.of("1m", "3m", "all")) {
            Map<String, HistoryResponse> old = new TreeMap<>();
            for (String b : h.brands()) old.put(b, HistoryResponse.of(h, b, range, today));
            String expected = jsonMapper.writeValueAsString(old);
            assertNotEquals(previous, expected, "range마다 본문이 달라야 다른 range를 넘기는 실수가 드러난다: " + range);
            previous = expected;

            String body = mvc.perform(get("/api/history").param("range", range))
                    .andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
            assertEquals(expected, body, range);
            // 두 번째 요청(저장분)도 같다
            assertEquals(expected, mvc.perform(get("/api/history").param("range", range))
                    .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8), range + " 저장분");

            for (String brand : h.brands()) {
                assertFalse(old.get(brand).best().isEmpty(), brand);
                String one = mvc.perform(get("/api/brands/{brand}/history", brand).param("range", range))
                        .andExpect(status().isOk())
                        .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
                assertEquals(jsonMapper.writeValueAsString(old.get(brand)), one, range + " " + brand);
            }
        }
    }
}
