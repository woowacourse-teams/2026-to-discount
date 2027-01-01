package com.discounttracker.analytics;

import tools.jackson.databind.JsonNode;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.NotDirectoryException;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * 방문 기록 파일의 자리와 이름(ADR-011). 설정값 {@code events.jsonl} 옆에 하루 한 파일씩 둔다.
 *
 * <pre>
 * events.jsonl                    한 파일로 쓰던 때의 기록
 * events/2027-01-04.jsonl         그날(서울 날짜) 서버가 쓴 기록
 * events/before/2026-08-01.jsonl  events.jsonl을 날짜로 나눈 것
 * events/before/whole.jsonl       나누기를 끝낸 events.jsonl. 이름을 바꾸는 이 한 번이 전환의 순간이다
 * events/before/done.json         whole.jsonl을 지운 뒤에도 전환이 끝났음을 알린다
 * events/erased.json              방문자를 지워 달라는 요청을 처리한 횟수
 * events/purged.json              여기 적힌 날까지는 원본이 없고 방문자 표에만 있다
 * visitor-table.json              방문자 표({@link VisitorTable})
 * </pre>
 *
 * <p>전환 전에는 {@code before/}를, 전환 뒤에는 {@code whole.jsonl}을 읽지 않는다. 둘을 함께 읽으면 같은 줄을 두 번 센다.
 */
final class EventLogFiles {

    private static final Pattern DAY_FILE = Pattern.compile("\\d{4}-\\d{2}-\\d{2}\\.jsonl");

    private final Path legacy;
    private final Path days;

    EventLogFiles(Path legacy) {
        this.legacy = legacy;
        String name = legacy.getFileName().toString();
        this.days = legacy.resolveSibling(name.endsWith(".jsonl") ? name.substring(0, name.length() - 6) : name + ".d");
    }

    Path legacy() {
        return legacy;
    }

    Path day(String day) {
        return days.resolve(day + ".jsonl");
    }

    Path before(String day) {
        return days.resolve("before").resolve(day + ".jsonl");
    }

    Path whole() {
        return days.resolve("before").resolve("whole.jsonl");
    }

    private Path done() {
        return days.resolve("before").resolve("done.json");
    }

    Path table() {
        return legacy.resolveSibling("visitor-table.json");
    }

    boolean split() {
        return Files.exists(whole()) || Files.exists(done());
    }

    /** 나누기를 끝낸 {@code events.jsonl}의 크기. */
    long wholeSize() throws IOException {
        try {
            return Files.size(whole());
        } catch (NoSuchFileException e) {
            return EventLogSnapshot.MAPPER.readTree(Files.readAllBytes(done())).path("bytes").asLong(-1);
        }
    }

    List<String> days() throws IOException {
        return dayNames(days);
    }

    List<String> beforeDays() throws IOException {
        return dayNames(days.resolve("before"));
    }

    /** 원본을 지운 마지막 날. 지운 적이 없으면 null. */
    LocalDate purgedThrough() throws IOException {
        Path file = days.resolve("purged.json");
        if (!Files.exists(file)) return null;
        try {
            JsonNode n = EventLogSnapshot.MAPPER.readTree(Files.readAllBytes(file));
            return LocalDate.parse(n.path("through").asString(""));
        } catch (RuntimeException e) {
            throw new IOException("삭제 기록을 읽지 못했다: " + file, e);
        }
    }

    /**
     * 방문자를 지워 달라는 요청을 처리한 횟수. 바뀌었으면 요약 스냅샷을 버린다. 안 버리면 지운 방문자가 되살아난다.
     */
    long erasures() throws IOException {
        Path file = days.resolve("erased.json");
        return Files.exists(file) ? EventLogSnapshot.MAPPER.readTree(Files.readAllBytes(file)).path("count").asLong(0) : 0;
    }

    private static List<String> dayNames(Path dir) throws IOException {
        try (Stream<Path> files = Files.list(dir)) {
            return files.map(p -> p.getFileName().toString()).filter(n -> DAY_FILE.matcher(n).matches())
                    .map(n -> n.substring(0, 10)).sorted().toList();
        } catch (NoSuchFileException | NotDirectoryException e) {
            return List.of();
        }
    }
}
