package com.discounttracker.banner;

import com.discounttracker.brand.BrandCatalog;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.AbstractResource;
import org.springframework.core.io.ByteArrayResource;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** {@code active()}가 입력(배너 목록 참조, 시각 유효 구간)이 바뀔 때만 다시 거른다(#583). */
class BannerCatalogMemoTest {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    static class Moving extends Clock {
        volatile Instant now;
        Moving(String local) { set(local); }
        void set(String local) { now = LocalDateTime.parse(local).atZone(SEOUL).toInstant(); }
        @Override public ZoneId getZone() { return SEOUL; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }
    }

    static class Swap extends AbstractResource {
        volatile String text;
        Swap(String text) { this.text = text; }
        @Override public String getDescription() { return "swap"; }
        @Override public boolean exists() { return true; }
        @Override public InputStream getInputStream() { return new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8)); }
    }

    private static String banner(String id, String extra, String starts, String ends) {
        return "  - id: " + id + "\n    brand: 교촌치킨\n    platform: baemin\n    url: https://example.test/" + id
                + "\n    amount: {won: 8000}\n" + extra + "    startsAt: '" + starts + "'\n    endsAt: '" + ends + "'\n";
    }

    private final Moving clock = new Moving("2026-12-26T12:00:10");
    private final BrandCatalog brands = new BrandCatalog(new ByteArrayResource(
            "brands:\n  교촌치킨:\n    category: chicken\n".getBytes(StandardCharsets.UTF_8)));

    private BannerCatalog catalog(Swap file) { return new BannerCatalog(file, clock, brands); }

    @Test
    void sameMinuteReturnsTheSameList() {
        var c = catalog(new Swap("banners:\n" + banner("a", "", "2026-12-26T00:00:00", "2026-12-26T23:59:59")));
        var first = c.active();
        clock.set("2026-12-26T12:00:50");
        assertSame(first, c.active());
        assertEquals(1, first.size());
        assertThrows(UnsupportedOperationException.class, () -> first.add(first.get(0)));
    }

    @Test
    void reloadGivesTheNewListAndSoldOutOnAtOnce() {
        String open = "banners:\n" + banner("a", "    firstCome: issue\n", "2026-12-26T00:00:00", "2026-12-26T23:59:59");
        Swap file = new Swap(open);
        var c = catalog(file);
        assertFalse(c.active().get(0).soldOut());
        file.text = "banners:\n" + banner("a", "    firstCome: issue\n    soldOutOn: 2026-12-26\n",
                "2026-12-26T00:00:00", "2026-12-26T23:59:59");
        assertTrue(c.reload());
        assertTrue(c.active().get(0).soldOut());
    }

    @Test
    void failedReloadKeepsTheOldListAndItsResult() {
        Swap file = new Swap("banners:\n" + banner("a", "", "2026-12-26T00:00:00", "2026-12-26T23:59:59"));
        var c = catalog(file);
        var first = c.active();
        file.text = "banners: [not closed";
        assertFalse(c.reload());
        assertSame(first, c.active());
    }

    @Test
    void secondBoundariesInsideOneMinute() {
        Swap file = new Swap("banners:\n"
                + banner("starts", "", "2026-12-26T09:00:30", "2026-12-26T23:59:59")
                + banner("ends", "", "2026-12-26T00:00:00", "2026-12-26T12:30:30"));
        var c = catalog(file);
        clock.set("2026-12-26T09:00:10");
        assertEquals(List.of("ends"), c.active().stream().map(Banner::id).toList());
        clock.set("2026-12-26T09:00:31");
        assertEquals(2, c.active().size());
        clock.set("2026-12-26T12:30:10");
        assertEquals(2, c.active().size());
        clock.set("2026-12-26T12:30:31");
        assertEquals(List.of("starts"), c.active().stream().map(Banner::id).toList());
    }
}
