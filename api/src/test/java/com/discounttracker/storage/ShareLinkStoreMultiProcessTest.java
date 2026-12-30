package com.discounttracker.storage;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

class ShareLinkStoreMultiProcessTest {
    @TempDir Path temp;

    /** 일꾼은 다른 프로세스가 만든 코드를 하나라도 못 찾으면 종료 코드 3으로 끝난다. */
    @Test
    void everyProcessFindsLinksMadeByTheOthers() throws Exception {
        MultiProcess.run("share", temp.resolve("share-links.jsonl"), temp, 4, 200);
    }
}
