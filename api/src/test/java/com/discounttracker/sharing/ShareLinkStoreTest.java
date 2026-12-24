package com.discounttracker.sharing;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.ObjectMapper;
import java.nio.file.Path;
import static org.junit.jupiter.api.Assertions.*;

class ShareLinkStoreTest {
    @TempDir Path dir;
    @Test void persistsAndResolvesExactTargetAfterRestart() throws Exception {
        String path = dir.resolve("links.jsonl").toString();
        var target = new ShareLinkStore.Target("a".repeat(32), "도미노피자", "v1_" + "b".repeat(64));
        var first = new ShareLinkStore(new ObjectMapper(), path, "unused");
        String code = first.create(target);
        assertTrue(code.matches("[A-Za-z0-9_-]{16}"));
        assertEquals(code, first.create(target));
        var restarted = new ShareLinkStore(new ObjectMapper(), path, "unused");
        assertEquals(target, restarted.find(code));
        assertEquals(code, restarted.create(target));
        assertNull(restarted.find("missing"));
        assertNotEquals(code, restarted.create(new ShareLinkStore.Target("c".repeat(32), target.brand(), target.offerKey())));
    }
    private final ShareLinkStore.Target t1 = new ShareLinkStore.Target("a".repeat(32), "도미노피자", "v1_" + "b".repeat(64));
    private final ShareLinkStore.Target t2 = new ShareLinkStore.Target("c".repeat(32), "도미노피자", "v1_" + "d".repeat(64));

    @Test void findsLinkCreatedByOtherStoreOnSamePath() throws Exception {
        String path = dir.resolve("links.jsonl").toString();
        var a = new ShareLinkStore(new ObjectMapper(), path, "unused");
        var b = new ShareLinkStore(new ObjectMapper(), path, "unused");
        String code = a.create(t1);
        assertEquals(t1, b.find(code));
    }
    @Test void sameTargetFromBothStoresYieldsOneCode() throws Exception {
        Path file = dir.resolve("links.jsonl");
        var a = new ShareLinkStore(new ObjectMapper(), file.toString(), "unused");
        var b = new ShareLinkStore(new ObjectMapper(), file.toString(), "unused");
        String code = a.create(t1);
        assertEquals(code, b.create(t1));
        assertEquals(1, java.nio.file.Files.readAllLines(file).size());
    }
    @Test void missingCodeDoesNotRereadUnchangedFile() throws Exception {
        String path = dir.resolve("links.jsonl").toString();
        var a = new ShareLinkStore(new ObjectMapper(), path, "unused");
        var b = new ShareLinkStore(new ObjectMapper(), path, "unused");
        a.create(t1);
        assertNull(b.find("missing"));
        assertNull(b.find("missing"));
        String code = a.create(t2);
        assertEquals(t2, b.find(code));
    }
    @Test void partialTailIsReadAfterCompletion() throws Exception {
        Path file = dir.resolve("links.jsonl");
        var store = new ShareLinkStore(new ObjectMapper(), file.toString(), "unused");
        String full = new ObjectMapper().writeValueAsString(new ShareLinkStore.Entry("Abcdefghij_klmn-", t1));
        int cut = full.length() / 2;
        java.nio.file.Files.writeString(file, full.substring(0, cut));
        assertNull(store.find("Abcdefghij_klmn-"));
        java.nio.file.Files.writeString(file, full.substring(cut) + "\n", java.nio.file.StandardOpenOption.APPEND);
        assertEquals(t1, store.find("Abcdefghij_klmn-"));
    }
    @Test void rejectsInvalidTargets() throws Exception {
        var store = new ShareLinkStore(new ObjectMapper(), dir.resolve("links").toString(), "unused");
        assertThrows(IllegalArgumentException.class, () -> store.create(new ShareLinkStore.Target("bad", "브랜드", "v1_" + "b".repeat(64))));
        assertFalse(new ShareLinkStore.Target("a".repeat(32), "\n", "v1_" + "b".repeat(64)).valid());
    }
}
