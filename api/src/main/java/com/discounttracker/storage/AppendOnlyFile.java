package com.discounttracker.storage;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;

/**
 * 추가 전용 원장(한 줄에 JSON 하나)에 줄을 붙인다. 배포 중에는 두 인스턴스가 같은 파일에 쓴다.
 *
 * <p>8KB를 넘는 묶음은 나뉘어 써져 두 프로세스의 줄이 섞이므로 {@code <파일>.lock}을 잡고 쓴다.
 * 디스크가 차거나 프로세스가 죽어 줄바꿈 없는 꼬리가 남았으면 먼저 끊는다. 안 끊으면 새 줄이 그 꼬리에 붙어 함께 깨진다.
 */
public final class AppendOnlyFile {

    private static final Duration LOCK_TIMEOUT = Duration.ofSeconds(5);

    private AppendOnlyFile() {}

    /** {@code lines}는 줄바꿈으로 끝나야 한다. */
    public static void append(Path path, String lines) throws IOException {
        Path parent = path.toAbsolutePath().getParent();
        Files.createDirectories(parent);
        InterProcessFileLock.withLock(path.resolveSibling(path.getFileName() + ".lock"), LOCK_TIMEOUT, () -> {
            String text = endsWithoutNewline(path) ? "\n" + lines : lines;
            Files.writeString(path, text, StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            return null;
        });
    }

    private static boolean endsWithoutNewline(Path path) throws IOException {
        if (!Files.exists(path)) return false;
        try (FileChannel ch = FileChannel.open(path, StandardOpenOption.READ)) {
            ByteBuffer last = ByteBuffer.allocate(1);
            return ch.size() > 0 && ch.read(last, ch.size() - 1) == 1 && last.get(0) != '\n';
        }
    }
}
