package com.discounttracker.web;

import com.discounttracker.banner.BannerCatalog;
import com.discounttracker.banner.BannerProbe;
import com.discounttracker.comparison.BrandComparisonService;
import com.discounttracker.comparison.ComparisonProbe;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.function.IntSupplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/**
 * 응답 본문 계약(#583). {@code /api/brands}, {@code /api/banners}가 고정 입력과 고정 시각에서 파일과 같은 JSON을 낸다.
 * 목록을 들고 있게 바꾸는 변경이 응답을 바꾸지 않는다는 근거다. 입력은 {@code contracts/fixtures/}, 기대값은
 * {@code contracts/brands-response.json}, {@code banners-response.json}.
 *
 * <p>일부러 응답을 바꿀 때는 환경변수 CONTRACT_WRITE=1로 한 번 돌려 파일을 다시 쓰고 diff를 본다.
 */
@SpringBootTest(properties = {
        "discount.export-path=classpath:contracts/fixtures/export.json",
        "discount.history-path=classpath:contracts/fixtures/history.json",
        "discount.banners-path=classpath:contracts/fixtures/banners.yml",
        "discount.brands-path=classpath:contracts/fixtures/brands.yml",
        "discount.event-log-path=build/tmp/contract-events.jsonl",
        "analytics.snapshot.enabled=false"})
@AutoConfigureMockMvc
@Import(BrandsResponseContractTest.FixedClock.class)
class BrandsResponseContractTest {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    // 11:30: 오후 3시 오픈 전, 아침 배너(09~12시)가 기간 안. 15:30: 오픈 뒤, 아침 배너가 기간 밖.
    private static final String[] TIMES = {"2026-12-26T11:30:00", "2026-12-26T15:30:00"};
    private static final Path DIR = Path.of("src/test/resources/contracts");

    @Autowired MockMvc mvc;
    @Autowired SettableClock clock;
    @Autowired BrandComparisonService comparison;
    @Autowired BannerCatalog banners;
    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void brandsResponseMatchesFile() throws Exception {
        JsonNode[] actual = collect("/api/brands", () -> ComparisonProbe.computations(comparison));
        // 빈 응답끼리 같아서 통과하지 않게 먼저 본다.
        for (String t : TIMES) assertTrue(actual[0].get(t).size() > 0, t + " 브랜드 수");
        matches("brands-response.json", actual[0]);
        // 같은 시각에 연달아 부른 두 번째(들고 있던 결과)도 파일과 같다.
        matches("brands-response.json", actual[1]);
    }

    @Test
    void bannersResponseMatchesFile() throws Exception {
        JsonNode[] actual = collect("/api/banners", () -> BannerProbe.activeComputations(banners));
        assertTrue(actual[0].get(TIMES[0]).size() > 0, "배너 수");
        matches("banners-response.json", actual[0]);
        matches("banners-response.json", actual[1]);
    }

    /**
     * 시각마다 같은 요청을 연달아 두 번 부른다. [0]은 첫 번째(새로 계산), [1]은 두 번째(들고 있던 결과) 응답이다.
     * 시각을 옮긴 뒤 첫 요청은 앞 시각의 유효 구간 밖이라 반드시 계산하고, 두 번째는 계산하지 않음을 센다.
     */
    private JsonNode[] collect(String path, IntSupplier computations) throws Exception {
        var first = mapper.createObjectNode();
        var second = mapper.createObjectNode();
        for (String t : TIMES) {
            clock.set(LocalDateTime.parse(t).atZone(SEOUL).toInstant());
            int before = computations.getAsInt();
            first.set(t, request(path));
            int afterFirst = computations.getAsInt();
            // 세는 값이 실제로 움직인다는 양성 신호. 이게 없으면 아래 "늘지 않았다"가 빈 단언이 된다.
            assertTrue(afterFirst > before, t + " 첫 요청은 계산한다");
            second.set(t, request(path));
            assertEquals(afterFirst, computations.getAsInt(), t + " 두 번째 요청은 들고 있던 결과를 쓴다");
        }
        return new JsonNode[] {first, second};
    }

    private JsonNode request(String path) throws Exception {
        String body = mvc.perform(get(path)).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        return mapper.readTree(body);
    }

    private void matches(String file, JsonNode actual) throws Exception {
        Path p = DIR.resolve(file);
        if ("1".equals(System.getenv("CONTRACT_WRITE"))) {
            Files.writeString(p, mapper.writerWithDefaultPrettyPrinter().writeValueAsString(actual) + "\n",
                    StandardCharsets.UTF_8);
        }
        assertEquals(mapper.readTree(Files.readString(p, StandardCharsets.UTF_8)), actual, file);
    }

    static class SettableClock extends Clock {
        private volatile Instant now = Instant.parse("2026-12-26T00:00:00Z");
        void set(Instant at) { now = at; }
        @Override public ZoneId getZone() { return SEOUL; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class FixedClock {
        @Bean @Primary SettableClock settableClock() { return new SettableClock(); }
    }
}
