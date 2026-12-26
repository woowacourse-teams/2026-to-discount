package com.discounttracker.comparison;

import com.discounttracker.analytics.EventLog;
import com.discounttracker.analytics.PopularityIndex;
import com.discounttracker.banner.BannerCatalog;
import com.discounttracker.brand.BrandCatalog;
import com.discounttracker.history.HistoryRepository;
import com.discounttracker.offer.FirstComeLinkFilter;
import com.discounttracker.offer.Offer;
import com.discounttracker.offer.OfferRecord;
import com.discounttracker.offer.OfferRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.io.AbstractResource;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.Resource;
import tools.jackson.databind.ObjectMapper;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/** 비교 결과를 입력이 바뀔 때만 다시 조립한다(#583). 계산 횟수는 서비스의 계산 계수기로 센다. */
class BrandComparisonMemoTest {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final String BRANDS = """
            brands:
              굽네치킨:
                aliases: [goobne]
                links:
                  baemin: https://s.baemin.com/goobne
              교촌치킨:
                category: chicken
              도미노피자:
                category: pizza
            """;

    /** 시험이 옮기는 시계. 깨우는 쪽(getZone)을 한 번 멈출 수 있다. */
    static class TestClock extends Clock {
        volatile Instant now;
        volatile CountDownLatch entered;
        volatile CountDownLatch release;

        TestClock(String local) { set(local); }

        void set(String local) { now = LocalDateTime.parse(local).atZone(SEOUL).toInstant(); }

        @Override public ZoneId getZone() {
            CountDownLatch in = entered, out = release;
            if (in != null) {
                entered = null;
                in.countDown();
                try { out.await(10, TimeUnit.SECONDS); } catch (InterruptedException e) { throw new IllegalStateException(e); }
            }
            return SEOUL;
        }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }
    }

    /** reload()로 내용을 갈아끼우는 파일 대역. */
    static class SwapResource extends AbstractResource {
        volatile String text;
        SwapResource(String text) { this.text = text; }
        @Override public String getDescription() { return "swap"; }
        @Override public boolean exists() { return true; }
        @Override public InputStream getInputStream() throws IOException {
            return new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8));
        }
    }

    /** reload()가 새 목록으로 갈아끼우는 저장소 대역. */
    static class SwapRepo extends OfferRepository {
        volatile List<OfferRecord> records;
        SwapRepo(List<OfferRecord> records) { super(null); this.records = records; }
        void swap(List<OfferRecord> next) { records = new ArrayList<>(next); }
        @Override public void reload() { }
        @Override public List<OfferRecord> findAll() { return records; }
    }

    private static OfferRecord rec(String platform, String brand, int amount) {
        return OfferRecord.builder(platform, brand).amount(amount).offerType("discount")
                .rawText(amount + "원").capturedAt("2026-12-26T10:00:00+09:00").screenshotPath("x.jpg")
                .soldOut(false).build();
    }

    private static final String NO_BANNERS = "banners: []";

    private final TestClock clock = new TestClock("2026-12-26T12:00:10");
    private final SwapRepo repo = new SwapRepo(List.of(rec("baemin", "교촌치킨", 5000)));
    private final SwapResource bannerFile = new SwapResource(NO_BANNERS);
    private final SwapResource historyFile = new SwapResource("{\"days\":[],\"coverage\":[]}");
    private BrandCatalog brandCatalog = new BrandCatalog(new ByteArrayResource(BRANDS.getBytes(StandardCharsets.UTF_8)));
    private BannerCatalog banners = new BannerCatalog(bannerFile, clock, brandCatalog);
    private HistoryRepository history = new HistoryRepository(historyFile);

    private BrandComparisonService service() { return service(null); }

    private BrandComparisonService service(PopularityIndex popularity) {
        return new BrandComparisonService(repo, brandCatalog, banners, clock, popularity, "", history);
    }

    private static List<String> names(List<BrandComparison> cards) {
        return cards.stream().map(BrandComparison::name).toList();
    }

    private static Offer offerOf(List<BrandComparison> cards, String brand) {
        return cards.stream().filter(c -> c.name().equals(brand)).findFirst().orElseThrow().offers().get(0);
    }

    @Test
    void secondCallInTheSameMinuteDoesNotRecompute() {
        var svc = service();
        var first = svc.compare();
        clock.set("2026-12-26T12:00:50");
        var second = svc.compare();
        assertEquals(1, svc.computations());
        assertSame(first, second);
        assertEquals(List.of("교촌치킨"), names(first));
    }

    @Test
    void ledgerReloadGivesTheNewList() {
        var svc = service();
        assertEquals(List.of("교촌치킨"), names(svc.compare()));
        repo.swap(List.of(rec("baemin", "교촌치킨", 5000), rec("baemin", "도미노피자", 7000)));
        assertEquals(List.of("도미노피자", "교촌치킨"), names(svc.compare()));
        assertEquals(2, svc.computations());
    }

    @Test
    void bannerReloadWithSoldOutOnShowsSoldOutAtOnce() {
        String open = """
                banners:
                  - id: goobne-8000
                    brand: goobne
                    platform: baemin
                    url: https://example.test/a
                    amount: {won: 8000}
                    firstCome: issue
                    startsAt: '2026-12-26T00:00:00'
                    endsAt: '2026-12-26T23:59:59'
                """;
        bannerFile.text = open;
        banners.reload();
        var svc = service();
        assertFalse(offerOf(svc.compare(), "굽네치킨").soldOut(), "갈아끼우기 전에는 열림");
        bannerFile.text = open.replace("firstCome: issue", "firstCome: issue\n    soldOutOn: 2026-12-26");
        assertTrue(banners.reload());
        assertTrue(offerOf(svc.compare(), "굽네치킨").soldOut());
    }

    @Test
    void historyReloadChangesNovelty() {
        var svc = service();
        assertNull(offerOf(svc.compare(), "교촌치킨").isNew());
        historyFile.text = "{\"days\":[{\"date\":\"2026-12-25\",\"platform\":\"baemin\",\"brand\":\"교촌치킨\","
                + "\"state\":\"published\",\"max\":5000}],\"coverage\":[{\"date\":\"2026-12-25\",\"platforms\":[\"baemin\"]}]}";
        assertTrue(history.reload());
        assertEquals(Boolean.FALSE, offerOf(svc.compare(), "교촌치킨").isNew());
    }

    @Test
    void popularityRefreshReachesTheResult(@TempDir Path dir) throws Exception {
        Path log = dir.resolve("events.jsonl");
        Files.writeString(log, click("v1"), StandardCharsets.UTF_8);
        var idx = new PopularityIndex(new EventLog(log.toString(), new ObjectMapper()), new ObjectMapper(), clock);
        var svc = service(idx);
        assertEquals(1, svc.compare().get(0).popularityToday());

        // 10분 안(같은 분)에는 새 누름이 있어도 다시 세지 않고 계산도 안 한다
        Files.writeString(log, click("v1") + click("v2"), StandardCharsets.UTF_8);
        clock.set("2026-12-26T12:00:40");
        assertEquals(1, svc.compare().get(0).popularityToday());
        assertEquals(1, svc.computations());

        // 10분이 지나면 인기 표가 다시 세지고 결과가 바뀐다. 갱신은 compare 안에서만 일어난다
        clock.set("2026-12-26T12:11:00");
        assertEquals(2, svc.compare().get(0).popularityToday());
    }

    private static String click(String visitor) {
        return "{\"ts\":\"2026-12-26T11:00:00+09:00\",\"event\":\"banner_click\",\"visitorId\":\"" + visitor
                + "\",\"props\":{\"brand\":\"교촌치킨\"}}\n";
    }

    @Test
    void firstComeOpeningTimeSwitchesTheLinkAtTheMinute() {
        repo.swap(List.of(OfferRecord.builder("baemin", "굽네치킨").amount(6000).offerType("discount")
                .section("배짱할인 선착순").conditions("오후 3시 오픈 선착순").rawText("6,000원")
                .capturedAt("2026-12-26T10:00:00+09:00").screenshotPath("x.jpg").soldOut(false).build()));
        var svc = service();
        clock.set("2026-12-26T14:59:10");
        assertEquals(FirstComeLinkFilter.BAEMIN_BAEJJANG_HUB_LINK, offerOf(svc.compare(), "굽네치킨").link());
        clock.set("2026-12-26T14:59:50");
        svc.compare();
        assertEquals(1, svc.computations(), "같은 분 안 두 번째는 계산 0회");
        clock.set("2026-12-26T15:00:00");
        assertNotEquals(FirstComeLinkFilter.BAEMIN_BAEJJANG_HUB_LINK, offerOf(svc.compare(), "굽네치킨").link());
    }

    @Test
    void dateChangeDropsAnExpiredOffer() {
        repo.swap(List.of(rec("baemin", "교촌치킨", 5000), OfferRecord.builder("baemin", "도미노피자").amount(7000)
                .offerType("discount").rawText("7,000원").capturedAt("2026-12-26T10:00:00+09:00")
                .screenshotPath("x.jpg").soldOut(false).expiresAt("2026-12-26").build()));
        var svc = service();
        clock.set("2026-12-26T23:59:30");
        assertTrue(names(svc.compare()).contains("도미노피자"));
        clock.set("2026-12-27T00:00:00");
        assertFalse(names(svc.compare()).contains("도미노피자"));
    }

    @Test
    void bannerSecondBoundariesAreHonouredInsideTheSameMinute() {
        bannerFile.text = """
                banners:
                  - id: starts
                    brand: 굽네치킨
                    platform: baemin
                    url: https://example.test/a
                    amount: {won: 8000}
                    startsAt: '2026-12-26T09:00:30'
                    endsAt: '2026-12-26T23:59:59'
                  - id: ends
                    brand: 도미노피자
                    platform: baemin
                    url: https://example.test/b
                    amount: {won: 9000}
                    startsAt: '2026-12-26T00:00:00'
                    endsAt: '2026-12-26T12:30:30'
                """;
        banners.reload();
        var svc = service();
        clock.set("2026-12-26T09:00:10");
        assertFalse(names(svc.compare()).contains("굽네치킨"));
        clock.set("2026-12-26T09:00:31");
        assertTrue(names(svc.compare()).contains("굽네치킨"));
        clock.set("2026-12-26T12:30:10");
        assertTrue(names(svc.compare()).contains("도미노피자"));
        clock.set("2026-12-26T12:30:31");
        assertFalse(names(svc.compare()).contains("도미노피자"));
    }

    @Test
    void aReloadDuringComputationDoesNotLeaveTheOldResultUnderTheNewKey() throws Exception {
        var svc = service();
        clock.entered = new CountDownLatch(1);
        clock.release = new CountDownLatch(1);
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<List<BrandComparison>> slow = pool.submit(() -> svc.compare());   // 입력을 집은 뒤 getZone에서 멈춘다
            assertTrue(awaitEntered(), "계산이 멈췄다");
            repo.swap(List.of(rec("baemin", "교촌치킨", 5000), rec("baemin", "도미노피자", 7000)));
            clock.release.countDown();
            assertEquals(List.of("교촌치킨"), names(slow.get(10, TimeUnit.SECONDS)));
        } finally {
            pool.shutdownNow();
        }
        assertEquals(List.of("도미노피자", "교촌치킨"), names(svc.compare()));
    }

    private boolean awaitEntered() throws InterruptedException {
        for (int i = 0; i < 1000 && clock.entered != null; i++) Thread.sleep(10);
        return clock.entered == null;
    }

    @Test
    void concurrentRequestsComputeOnce() throws Exception {
        var svc = service();
        int n = 8;
        ExecutorService pool = Executors.newFixedThreadPool(n);
        CyclicBarrier gate = new CyclicBarrier(n);
        try {
            List<Future<List<BrandComparison>>> out = new ArrayList<>();
            for (int i = 0; i < n; i++) out.add(pool.submit(() -> { gate.await(); return svc.compare(); }));
            var first = out.get(0).get(10, TimeUnit.SECONDS);
            for (var f : out) assertSame(first, f.get(10, TimeUnit.SECONDS));
        } finally {
            pool.shutdownNow();
        }
        assertEquals(1, svc.computations());
    }

    @Test
    void returnedListsCannotBeChanged() {
        var cards = service().compare();
        assertThrows(UnsupportedOperationException.class, () -> cards.add(cards.get(0)));
        assertThrows(UnsupportedOperationException.class, () -> cards.get(0).offers().add(cards.get(0).offers().get(0)));
    }
}
