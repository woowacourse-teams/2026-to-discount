package com.discounttracker.analytics;

import tools.jackson.databind.JsonNode;

import java.io.IOException;
import java.nio.file.Files;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * 방문자 표(ADR-011). 원본을 지운 날의 방문자별 값을 1년 동안 담는다. 서버는 읽기만 한다.
 *
 * <p>담는 것은 방문자 번호, 방문 날짜, 날짜별 할인 링크와 배너 클릭 수, 쿠폰 설문 답변 여부, PMF 설문의 답한 횟수와 마지막 날짜,
 * 닫음 여부, 개발 기기와 봇 표시뿐이다. 시각, 세션, IP 해시, 검색어, 브랜드, 기기, 유입은 담지 않는다.
 *
 * @param through 이날까지 담겼다. 원본은 그다음 날부터 읽는다. 표가 없으면 null
 */
record VisitorTable(LocalDate through, Map<String, Row> rows) {

    static final ZoneId KST = ZoneId.of("Asia/Seoul");
    /** 방문자 번호와 방문 날짜를 두는 기간. */
    static final int KEEP_YEARS = 1;
    private static final int VERSION = 1;

    /**
     * @param days     방문 날짜
     * @param clicks   날짜 -> 할인 링크와 배너 클릭 수
     * @param last     이 방문자의 줄이 있던 마지막 날
     * @param pmfLast  PMF 설문에 마지막으로 답한 날. 없으면 null
     */
    record Row(Set<String> days, Map<String, Integer> clicks, String last, boolean answered, boolean dev,
               int pmfRounds, LocalDate pmfLast, boolean pmfClosed) {
    }

    /** 이날보다 앞선 날짜는 표에서도 집계에서도 뺀다. */
    static String oldestKept(LocalDate today) {
        return today.minusYears(KEEP_YEARS).toString();
    }

    /**
     * 원본을 지운 적이 없으면 표가 없어도 된다(빈 표). 지웠는데 표가 없거나 덜 담겼거나 깨졌으면 던진다.
     * 빈 값으로 넘어가면 이미 답한 사람에게 설문이 다시 뜬다.
     */
    static VisitorTable load(EventLogFiles files) throws IOException {
        LocalDate purged = files.purgedThrough();
        if (!Files.exists(files.table())) {
            if (purged != null) throw new IOException("원본을 " + purged + "까지 지웠는데 방문자 표가 없다: " + files.table());
            return new VisitorTable(null, Map.of());
        }
        VisitorTable table;
        try {
            table = parse(EventLogSnapshot.MAPPER.readTree(Files.readAllBytes(files.table())));
        } catch (RuntimeException e) {
            throw new IOException("방문자 표를 읽지 못했다: " + files.table(), e);
        }
        if (purged != null && table.through().isBefore(purged)) {
            throw new IOException("방문자 표가 " + table.through() + "까지인데 원본은 " + purged + "까지 지웠다");
        }
        return table;
    }

    private static VisitorTable parse(JsonNode n) {
        if (n.path("version").asInt(-1) != VERSION) throw new IllegalStateException("모르는 버전");
        Map<String, Row> rows = new HashMap<>();
        for (Map.Entry<String, JsonNode> e : n.path("visitors").properties()) {
            JsonNode v = e.getValue();
            Set<String> days = new HashSet<>();
            for (JsonNode d : v.path("days")) days.add(d.asString());
            Map<String, Integer> clicks = new HashMap<>();
            for (Map.Entry<String, JsonNode> c : v.path("clicks").properties()) clicks.put(c.getKey(), c.getValue().asInt());
            String pmfLast = v.path("pmfLast").asString(null);
            rows.put(e.getKey(), new Row(days, clicks, v.path("last").asString(null), v.path("answered").asBoolean(false),
                    v.path("dev").asBoolean(false), v.path("pmfRounds").asInt(0),
                    pmfLast == null ? null : LocalDate.parse(pmfLast), v.path("pmfClosed").asBoolean(false)));
        }
        return new VisitorTable(LocalDate.parse(n.path("through").asString("")), rows);
    }
}
