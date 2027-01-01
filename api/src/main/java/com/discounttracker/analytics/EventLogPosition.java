package com.discounttracker.analytics;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

import java.time.LocalDate;
import java.util.Map;
import java.util.TreeMap;

/**
 * 한 집계가 방문 기록을 어디까지 읽었나. 파일마다 읽은 바이트를 적고, 한 줄을 넘길 때마다 옮긴다.
 * 그래서 읽다가 멈춰도 이미 더한 줄을 다시 더하지 않는다.
 */
final class EventLogPosition {

    /** 자정 무렵 두 인스턴스가 어제 파일에 늦게 쓸 수 있어 마지막 날부터 이만큼 앞 파일까지 다시 본다. */
    static final int LATE_DAYS = 2;

    /** 방문자 표에 이미 든 마지막 날. 이날까지의 파일은 읽지 않는다. 표를 쓰지 않으면 null. */
    final LocalDate through;
    long legacy;
    /** {@code before/} 파일을 다 읽었나(또는 같은 줄을 {@code events.jsonl}로 이미 읽었나). */
    boolean beforeDone;
    final Map<String, Long> before = new TreeMap<>();
    final TreeMap<String, Long> days = new TreeMap<>();

    EventLogPosition(LocalDate through) {
        this.through = through;
    }

    boolean inTable(String day) {
        return through != null && day.compareTo(through.toString()) <= 0;
    }

    /** 아직 줄이 더 붙을 수 있는 날인가. */
    boolean open(String day) {
        return days.isEmpty()
                || day.compareTo(LocalDate.parse(days.lastKey()).minusDays(LATE_DAYS).toString()) >= 0;
    }

    boolean sameAs(JsonNode saved) {
        return toJson().equals(saved);
    }

    ObjectNode toJson() {
        ObjectNode n = EventLogSnapshot.MAPPER.createObjectNode();
        if (through != null) n.put("through", through.toString());
        n.put("legacy", legacy);
        n.put("beforeDone", beforeDone);
        ObjectNode d = n.putObject("days");
        days.forEach(d::put);
        return n;
    }

    static EventLogPosition fromJson(JsonNode n) {
        String through = n.path("through").asString(null);
        EventLogPosition p = new EventLogPosition(through == null ? null : LocalDate.parse(through));
        p.legacy = n.path("legacy").asLong();
        p.beforeDone = n.path("beforeDone").asBoolean();
        for (Map.Entry<String, JsonNode> e : n.path("days").properties()) p.days.put(e.getKey(), e.getValue().asLong());
        return p;
    }
}
