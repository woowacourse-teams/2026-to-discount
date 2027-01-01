package com.discounttracker.analytics;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * 원장 집계의 요약 스냅샷(2026-10-16). 재시작 때 원장 전체(N줄)를 다시 읽지 않도록 집계 상태와 읽은 자리를
 * 원장 옆 파일({@code events.jsonl.<이름>.snapshot.json})에 둔다. 스냅샷은 방문자 표와 원장에서 다시 만들 수 있는
 * 캐시일 뿐이다 — 원장은 읽기만 하고, 스냅샷이 없거나 깨졌거나 버전·원장과 안 맞으면 경고하고 처음부터 읽는다.
 *
 * <p>원장과 맞는지는 아직 줄이 붙을 수 있는 파일마다 두 가지로 본다: 자리가 파일 크기 이하인가, 파일 앞 4KB(자리가
 * 그보다 작으면 자리까지)와 자리 바로 앞 4KB의 해시가 같은가. 같은 크기 이상으로 갈아끼운 원장도 걸러진다.
 */
final class EventLogSnapshot {

    private static final Logger log = LoggerFactory.getLogger(EventLogSnapshot.class);
    private static final int HEAD = 4096;
    static final ObjectMapper MAPPER = JsonMapper.builder().build();

    private final Path file;
    private final EventLogFiles files;
    private final int version;

    EventLogSnapshot(EventLogFiles files, String name, int version) {
        this.files = files;
        Path logPath = files.legacy();
        this.file = logPath.resolveSibling(logPath.getFileName() + "." + name + ".snapshot.json");
        this.version = version;
    }

    Path file() {
        return file;
    }

    record Loaded(EventLogPosition position, JsonNode state) {}

    /** 맞는 스냅샷이 있으면 읽은 자리와 {@code state}, 아니면 null(경고 로그). */
    Loaded load() {
        if (!Files.exists(file)) {
            log.warn("스냅샷 없음, 원장을 처음부터 읽는다: {}", file);
            return null;
        }
        try {
            JsonNode n = MAPPER.readTree(Files.readAllBytes(file));
            if (n.path("version").asInt(-1) != version) {
                log.warn("스냅샷 버전이 다르다({} != {}), 처음부터 읽는다: {}", n.path("version").asInt(-1), version, file);
                return null;
            }
            if (n.path("erasures").asLong(0) != files.erasures()) {
                log.warn("그 뒤로 지운 방문자가 있어 처음부터 읽는다: {}", file);
                return null;
            }
            EventLogPosition pos = EventLogPosition.fromJson(n.path("position"));
            java.time.LocalDate purged = files.purgedThrough();
            if (purged != null && (pos.days.isEmpty() || pos.days.lastKey().compareTo(purged.toString()) <= 0)) {
                log.warn("스냅샷 뒤로 못 읽은 날의 원본이 이미 지워졌다, 처음부터 읽는다: {}", file);
                return null;
            }
            if (!marks(pos).equals(n.path("marks"))) {
                log.warn("스냅샷과 원장이 다르다(갈아끼움), 처음부터 읽는다: {}", file);
                return null;
            }
            if (!n.path("state").isObject()) {
                log.warn("스냅샷에 state가 없다, 처음부터 읽는다: {}", file);
                return null;
            }
            return new Loaded(pos, n.path("state"));
        } catch (IOException | RuntimeException e) {             // Jackson 3 파싱 오류는 비검사 예외다(ADR-012)
            log.warn("스냅샷을 못 읽어 처음부터 읽는다: {} ({})", file, e.toString());
            return null;
        }
    }

    /**
     * tmp에 다 쓴 뒤 원자적으로 바꾼다. 실패하면 기존 스냅샷은 그대로 두고 경고만 남긴다.
     *
     * @param erasures 이 집계를 시작할 때의 {@link EventLogFiles#erasures()}. 지금 값을 적으면 지우기 전 집계가 살아남는다
     */
    void save(EventLogPosition pos, long erasures, JsonNode state) {
        Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
        try {
            ObjectNode n = MAPPER.createObjectNode();
            n.put("version", version);
            n.put("erasures", erasures);
            n.set("position", pos.toJson());
            n.set("marks", marks(pos));
            n.set("state", state);
            Files.write(tmp, MAPPER.writeValueAsBytes(n));
            Files.move(tmp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException | RuntimeException e) {
            log.warn("스냅샷을 못 썼다, 기존 것을 둔다: {} ({})", file, e.toString());
            try {
                Files.deleteIfExists(tmp);
            } catch (IOException ignored) {
                // tmp가 남아도 다음 저장이 덮는다
            }
        }
    }

    /** 줄이 더 붙을 수 있는 파일마다의 지문. 닫힌 날의 파일은 다시 읽지 않으므로 보지 않는다. */
    private JsonNode marks(EventLogPosition pos) throws IOException {
        ObjectNode n = MAPPER.createObjectNode();
        if (pos.legacy > 0) {
            boolean moved = files.split() && !pos.beforeDone;
            if (moved && !Files.exists(files.whole())) return n;
            n.put("legacy", mark(moved ? files.whole() : files.legacy(), pos.legacy));
        }
        for (var e : pos.days.entrySet()) {
            if (pos.open(e.getKey())) n.put(e.getKey(), mark(files.day(e.getKey()), e.getValue()));
        }
        return n;
    }

    /**
     * 읽은 자리까지가 그때 그 원장인지 가르는 지문. 앞 4KB와 읽은 자리 바로 앞 4KB를 함께 해시한다.
     * 앞만 보면 같은 머리로 뒤를 갈아끼운 원장을 못 알아본다(PR #89 리뷰). 읽은 앞부분 전체를 해시하면
     * 기동 때 원장 전체를 다시 읽어 스냅샷의 이유가 사라진다. 원장은 API만 이어 쓰는 파일이라 두 창으로 충분하다.
     */
    private static String mark(Path log, long offset) throws IOException {
        int len = (int) Math.min(HEAD, offset);
        ByteBuffer both = ByteBuffer.allocate(2 * len);
        try (FileChannel ch = FileChannel.open(log, StandardOpenOption.READ)) {
            if (ch.size() < offset) throw new IOException("원장이 읽은 자리보다 짧다: " + log);
            for (long start : new long[]{0, offset - len}) {
                both.limit(both.position() + len);
                while (both.hasRemaining()) {
                    if (ch.read(both, start + both.position() % Math.max(1, len)) < 0) {
                        throw new IOException("원장이 읽는 중에 짧아졌다: " + log);
                    }
                }
            }
        }
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(both.array()));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
