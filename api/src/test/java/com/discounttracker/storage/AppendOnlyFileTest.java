package com.discounttracker.storage;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.ObjectMapper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class AppendOnlyFileTest {
    @TempDir Path temp;

    /** 배포 중 두 인스턴스가 8KB를 넘는 묶음을 함께 쓰면 줄이 섞였다. 쓰기는 성공으로 끝나고 읽는 쪽은 깨진 줄을 건너뛴다. */
    @Test
    void fourProcessesNeverMixLines() throws Exception {
        Path file = temp.resolve("events.jsonl");

        MultiProcess.run("events", file, temp, 4, 500);

        Set<String> ids = new HashSet<>();
        ObjectMapper mapper = new ObjectMapper();
        for (String line : Files.readAllLines(file)) ids.add(mapper.readTree(line).get("id").asString());
        assertThat(ids).hasSize(4 * 500 * 20);
    }

    @Test
    void halfWrittenTailDoesNotSwallowTheNextLine() throws Exception {
        Path file = temp.resolve("events.jsonl");
        Files.writeString(file, "{\"id\":1}\n{\"id\":");

        AppendOnlyFile.append(file, "{\"id\":3}\n");
        AppendOnlyFile.append(file, "{\"id\":4}\n");

        assertThat(Files.readAllLines(file)).containsExactly("{\"id\":1}", "{\"id\":", "{\"id\":3}", "{\"id\":4}");
    }
}
