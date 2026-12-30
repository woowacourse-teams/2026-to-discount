package com.discounttracker.sharing;

import com.discounttracker.storage.InterProcessFileLock;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;

/** 한 서버의 영구 append 원장. 외부 URL 대신 검증한 혜택 식별 정보만 저장한다. */
@Service
public class ShareLinkStore {
    public record Target(String shareId, String brand, String offerKey) {
        public boolean valid() {
            return shareId != null && shareId.matches("[a-f0-9]{32}")
                    && brand != null && !brand.isBlank() && brand.length() <= 120
                    && brand.chars().noneMatch(Character::isISOControl)
                    && offerKey != null && offerKey.matches("v1_[a-f0-9]{64}");
        }
    }
    public record Entry(String code, Target target) {}
    private static final Duration LOCK_TIMEOUT = Duration.ofSeconds(5);
    private final Path path;
    private static final Logger log = LoggerFactory.getLogger(ShareLinkStore.class);
    private final ObjectMapper mapper;
    private final SecureRandom random = new SecureRandom();
    private final Map<String, Target> entries = new HashMap<>();
    private final Map<Target, String> codes = new HashMap<>();
    /** 지금까지 반영한 바이트 위치. 마지막 완결 줄(\n)의 끝. */
    private long readOffset = 0;

    public ShareLinkStore(ObjectMapper mapper, @Value("${discount.share-links-path:}") String configured,
                          @Value("${discount.event-log-path:data/events.jsonl}") String events) throws IOException {
        this.mapper = mapper;
        path = configured.isBlank() ? Path.of(events).toAbsolutePath().resolveSibling("share-links.jsonl") : Path.of(configured).toAbsolutePath();
        refreshIfGrown(true);
    }

    /** 파일이 커졌으면 새로 붙은 완결 줄만 반영한다. 크기가 같으면 파일을 열지 않는다. */
    private void refreshIfGrown(boolean strict) throws IOException {
        if (!Files.exists(path)) return;
        long size = Files.size(path);
        if (size <= readOffset) return;
        byte[] buf = new byte[(int) (size - readOffset)];
        int read = 0;
        try (FileChannel ch = FileChannel.open(path, StandardOpenOption.READ)) {
            ch.position(readOffset);
            ByteBuffer bb = ByteBuffer.wrap(buf);
            while (bb.hasRemaining()) {
                int n = ch.read(bb);
                if (n < 0) break;
                read += n;
            }
        }
        int end = -1;
        for (int i = read - 1; i >= 0; i--) {
            if (buf[i] == '\n') { end = i; break; }
        }
        // 끝에 \n 없는 꼬리는 다른 프로세스가 쓰는 중일 수 있어 다음에 다시 읽는다.
        if (end < 0) return;
        String text = new String(buf, 0, end + 1, StandardCharsets.UTF_8);
        for (String line : text.split("\n")) {
            if (!line.isBlank()) apply(line, strict);
        }
        readOffset += end + 1;
    }

    private void apply(String line, boolean strict) {
        Entry entry;
        try {
            entry = mapper.readValue(line, Entry.class);
        } catch (JacksonException e) {
            // 쓰다 죽어 반쪽 남은 줄 하나로 앱 전체가 안 뜨면 안 된다. 그 줄만 건너뛴다(ReportLedger와 같다).
            log.warn("공유 링크 원장의 깨진 줄을 건너뛴다: {}", e.getOriginalMessage());
            return;
        }
        if (entry == null || entry.code() == null || !entry.code().matches("[A-Za-z0-9_-]{16}") || entry.target() == null || !entry.target().valid()) {
            if (strict) throw new IllegalStateException("Invalid share link record");
            log.warn("공유 링크 원장의 형식이 틀린 줄을 건너뛴다");
            return;
        }
        entries.put(entry.code(), entry.target());
        codes.putIfAbsent(entry.target(), entry.code());
    }

    public synchronized String create(Target target) throws IOException {
        // 백업용 잠금은 공유라 두 인스턴스의 쓰기를 막지 않는다. 쓴 뒤 자리를 파일 끝으로 옮기므로,
        // 막지 않으면 그 사이 다른 인스턴스가 붙인 줄을 건너뛰어 그 코드가 재시작 전까지 404다.
        return InterProcessFileLock.withOperationsWrite(() -> InterProcessFileLock.withLock(
                path.resolveSibling(path.getFileName() + ".lock"), LOCK_TIMEOUT, () -> createLocked(target)));
    }

    private String createLocked(Target target) throws IOException {
        if (!target.valid()) throw new IllegalArgumentException("Invalid share target");
        refreshIfGrown(false);
        // 잠금 안이라 쓰는 중인 다른 프로세스는 없으니 \n 없는 꼬리는 최종 상태다.
        // 줄바꿈으로 끊어 새 줄과 붙지 않게 하고, 그 꼬리를 한 번 더 읽는다. 완결 JSON이면 반영되고 깨졌으면 경고 후 건너뛴다.
        if (endsWithoutNewline()) {
            Files.writeString(path, "\n", StandardOpenOption.APPEND);
            refreshIfGrown(false);
        }
        if (codes.containsKey(target)) return codes.get(target);
        byte[] bytes = new byte[12];
        String code;
        do { random.nextBytes(bytes); code = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes); } while (entries.containsKey(code));
        Files.createDirectories(path.getParent());
        Files.writeString(path, mapper.writeValueAsString(new Entry(code, target)) + "\n", StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        readOffset = Files.size(path);
        entries.put(code, target);
        codes.put(target, code);
        return code;
    }

    private boolean endsWithoutNewline() throws IOException {
        if (!Files.exists(path)) return false;
        long size = Files.size(path);
        if (size == 0) return false;
        try (FileChannel ch = FileChannel.open(path, StandardOpenOption.READ)) {
            ByteBuffer one = ByteBuffer.allocate(1);
            ch.position(size - 1);
            ch.read(one);
            return one.get(0) != '\n';
        }
    }

    public synchronized Target find(String code) {
        Target found = entries.get(code);
        if (found != null) return found;
        try {
            refreshIfGrown(false);
        } catch (IOException e) {
            log.warn("공유 링크 원장을 다시 읽지 못했다: {}", e.getMessage());
        }
        return entries.get(code);
    }
}
