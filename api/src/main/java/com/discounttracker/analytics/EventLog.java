package com.discounttracker.analytics;

import com.discounttracker.storage.AppendOnlyFile;
import tools.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.LongConsumer;

/**
 * 방문 이벤트를 JSONL로 append한다.
 *
 * <p>DB를 두지 않는다 — 원장(log.jsonl)과 같은 방식이라 도구가 하나로 통일되고,
 * 이 규모에서는 {@code jq} 한 줄이면 집계가 끝난다. 한 줄이 곧 이벤트 하나라
 * 중간에 프로세스가 죽어도 그 줄까지는 온전하다.
 *
 * <p>하루 한 파일로 나눠 쓸 수 있다(ADR-011). 파일의 자리와 순서는 {@link EventLogFiles}에 있다.
 */
@Component
public class EventLog {

    private final Path path;
    private final EventLogFiles files;
    private final ObjectMapper mapper;
    private final boolean daily;

    public EventLog(String path, ObjectMapper mapper) {
        this(path, mapper, false);
    }

    /** @param daily 새 줄을 하루 파일에 쓴다. 옛 파일을 이미 나눴으면 이 값과 관계없이 하루 파일에 쓴다. */
    @Autowired
    public EventLog(@Value("${discount.event-log-path:data/events.jsonl}") String path,
                    ObjectMapper mapper, @Value("${discount.event-log-daily:false}") boolean daily) {
        this.path = Path.of(path);
        this.files = new EventLogFiles(this.path);
        this.mapper = mapper;
        this.daily = daily;
    }

    /** 배치를 한 번에 쓴다. 다른 인스턴스와 겹쳐도 줄이 섞이지 않는다({@link AppendOnlyFile}). */
    public synchronized void append(List<VisitEvent> events) {
        if (events.isEmpty()) return;
        try {
            AppendOnlyFile.append(path, () -> {
                boolean byDay = daily || files.split();
                Map<Path, StringBuilder> out = new LinkedHashMap<>();
                for (VisitEvent e : events) {
                    // Jackson 3은 직렬화 오류가 비검사 예외(JacksonException)라 감싸지 않는다.
                    out.computeIfAbsent(byDay ? files.day(dayOf(e.ts())) : path, k -> new StringBuilder())
                            .append(mapper.writeValueAsString(e)).append('\n');
                }
                Map<Path, String> text = new LinkedHashMap<>();
                out.forEach((file, sb) -> text.put(file, sb.toString()));
                return text;
            });
        } catch (IOException ex) {
            throw new UncheckedIOException("이벤트 기록 실패: " + path, ex);
        }
    }

    /** 시각의 서울 날짜. 앞 10자를 자르지 않는다. {@code Z}로 끝나는 시각은 하루 어긋난다. */
    private static String dayOf(String ts) {
        try {
            return OffsetDateTime.parse(ts).atZoneSameInstant(VisitorTable.KST).toLocalDate().toString();
        } catch (DateTimeParseException | NullPointerException e) {
            return LocalDate.now(VisitorTable.KST).toString();
        }
    }

    Path path() {
        return path;
    }

    EventLogFiles files() {
        return files;
    }

    /**
     * {@code pos} 뒤로 새로 붙은 줄을 날짜순으로 넘기고 {@code pos}를 옮긴다. 예외가 나도 {@code pos}는 넘긴 줄까지와 맞는다.
     *
     * <p>읽는 쪽(설문 판정, 인기)이 자리를 기억하고 새로 붙은 줄만 읽게 하려고 있다. 예전엔 요청마다
     * 파일 전체를 다시 훑었다 - 2026-10-14 원장 177MB, 34만 줄에서 설문 판정 한 번이 1.9초, 인기
     * 재계산이 10분마다 한 요청을 2초 붙잡았다. 쓰는 중인 마지막 줄은 줄바꿈이 없으니 다음 번에 읽는다.
     *
     * @param from 이날보다 앞선 하루 파일은 건너뛴다. 전부 읽으려면 null
     * @return 파일이 읽은 자리보다 짧아졌으면(갈아끼웠다) {@code false}. 읽는 쪽이 처음부터 다시 센다.
     *         보관 기간이 지나 파일이 사라진 것은 갈아끼운 것이 아니다
     */
    boolean readNew(EventLogPosition pos, LocalDate from, Consumer<String> sink) throws IOException {
        String oldest = from == null ? "" : from.toString();
        if (files.split() && !pos.beforeDone) {
            if (pos.legacy > 0) {
                // events.jsonl을 읽던 중에 나누기가 끝났다. 같은 줄이 before/에 있으니 그쪽은 읽지 않고, 덜 읽은 끝만 마저 읽는다.
                long size = files.wholeSize();
                if (size < pos.legacy) return false;
                if (size > pos.legacy) {
                    if (!Files.exists(files.whole())) return false;
                    if (!read(files.whole(), pos.legacy, n -> pos.legacy = n, sink)) return false;
                }
                pos.legacy = 0;
            } else {
                for (String day : files.beforeDays()) {
                    if (pos.inTable(day) || day.compareTo(oldest) < 0) continue;
                    if (!read(files.before(day), pos.before.getOrDefault(day, 0L), n -> pos.before.put(day, n), sink)) return false;
                }
                pos.before.clear();
            }
            pos.beforeDone = true;
        }
        if (!read(path, pos.legacy, n -> pos.legacy = n, sink)) return false;
        for (String day : files.days()) {
            if (pos.inTable(day) || day.compareTo(oldest) < 0) continue;
            Long known = pos.days.get(day);
            if (known != null && !pos.open(day)) continue;
            if (!read(files.day(day), known == null ? 0 : known, n -> pos.days.put(day, n), sink)) return false;
        }
        return true;
    }

    private static boolean read(Path file, long offset, LongConsumer moved, Consumer<String> sink) throws IOException {
        // 자리를 먼저 옮긴다. 한 줄을 처리하다 예외가 나도 그 줄을 다시 더하지 않는다.
        return scan(file, offset, (line, next) -> {
            moved.accept(next);
            sink.accept(line);
        }) >= 0;
    }

    /**
     * 추가 전용 원장 하나(제보 원장 등)를 {@code offset}(바이트)부터 끝까지, 줄바꿈으로 끝난 온전한 줄만 넘긴다.
     *
     * @return 다음 자리. 파일이 없으면 {@code offset} 그대로. 파일이 {@code offset}보다 짧아졌으면
     *         (갈아끼웠다) {@code -1} - 읽는 쪽이 집계를 비우고 0부터 다시 읽는다
     */
    static long readFrom(Path path, long offset, Consumer<String> sink) throws IOException {
        return scan(path, offset, (line, next) -> sink.accept(line));
    }

    private interface LineSink {
        void accept(String line, long next);
    }

    private static long scan(Path path, long offset, LineSink sink) throws IOException {
        try (FileChannel ch = FileChannel.open(path, StandardOpenOption.READ)) {
            if (ch.size() < offset) return -1;
            ch.position(offset);
            InputStream in = Channels.newInputStream(ch);
            // 한 바이트씩 읽으면 177MB에 20초가 걸렸다(2026-10-14 로컬). 덩어리로 읽고 줄바꿈만 찾는다.
            byte[] chunk = new byte[1 << 16];
            ByteArrayOutputStream line = new ByteArrayOutputStream(512);
            long next = offset;
            int n;
            while ((n = in.read(chunk)) > 0) {
                int start = 0;
                for (int i = 0; i < n; i++) {
                    if (chunk[i] != '\n') continue;
                    line.write(chunk, start, i - start);
                    next += line.size() + 1;
                    sink.accept(line.toString(StandardCharsets.UTF_8), next);
                    line.reset();
                    start = i + 1;
                }
                line.write(chunk, start, n - start);
            }
            return next;
        } catch (NoSuchFileException e) {
            return offset;
        }
    }
}
