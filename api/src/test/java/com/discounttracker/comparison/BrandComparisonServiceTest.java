package com.discounttracker.comparison;

import com.discounttracker.history.OfferHistory;
import com.discounttracker.history.HistoryRepository;
import com.discounttracker.banner.BannerCatalog;
import com.discounttracker.brand.BrandCatalog;
import com.discounttracker.brand.Category;
import com.discounttracker.offer.DiscountTier;
import com.discounttracker.offer.LinkSource;
import com.discounttracker.offer.Offer;
import com.discounttracker.offer.OfferRecord;
import com.discounttracker.offer.OfferRepository;
import com.discounttracker.offer.OfferStatus;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ByteArrayResource;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class BrandComparisonServiceTest {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    /**
     * 만료 판정 기준 시각을 못박는다. 실제 시계를 쓰면 종료일이 든 레코드가
     * 어느 날부터 조용히 걸러져서, 어제까지 통과하던 테스트가 오늘 깨진다.
     */
    private static final Clock FIXED_TODAY =
            Clock.fixed(Instant.parse("2026-08-05T03:00:00Z"), SEOUL); // KST 2026-08-05 12:00

    /** 파일을 거치지 않고 레코드를 바로 넘기는 테스트용 저장소. */
    private OfferRepository repositoryWith(List<OfferRecord> records) {
        return new OfferRepository(null) {
            @Override public void reload() { }
            @Override public List<OfferRecord> findAll() { return records; }
        };
    }

    private BrandCatalog catalogWith(String yaml) {
        return new BrandCatalog(new ByteArrayResource(yaml.getBytes(StandardCharsets.UTF_8)));
    }

    private BrandComparisonService serviceWith(List<OfferRecord> records, String yaml) {
        return serviceWith(records, yaml, FIXED_TODAY);
    }

    private BrandComparisonService serviceWith(List<OfferRecord> records, String yaml, Clock clock) {
        return serviceWith(records, yaml, clock, "banners: []");
    }

    private BrandComparisonService serviceWith(List<OfferRecord> records, String yaml,
                                               Clock clock, String bannerYaml) {
        BrandCatalog brands = catalogWith(yaml);
        BannerCatalog banners = new BannerCatalog(
                new ByteArrayResource(bannerYaml.getBytes(StandardCharsets.UTF_8)), clock, brands);
        return new BrandComparisonService(repositoryWith(records), brands, banners, clock, null, "", HistoryRepository.of(OfferHistory.empty()));
    }

    private BrandComparisonService serviceWithHistory(List<OfferRecord> records, String yaml, Clock clock,
                                                      com.discounttracker.history.OfferHistory history) {
        BrandCatalog brands = catalogWith(yaml);
        BannerCatalog banners = new BannerCatalog(
                new ByteArrayResource("banners: []".getBytes(StandardCharsets.UTF_8)), clock, brands);
        return new BrandComparisonService(repositoryWith(records), brands, banners, clock, null, "", com.discounttracker.history.HistoryRepository.of(history));
    }

    @Test
    void offersCarryNoveltyFromHistory() {
        String brands = """
                brands:
                  청년피자:
                    category: pizza
                """;
        var history = new com.discounttracker.history.OfferHistory(
                List.of(new com.discounttracker.history.BrandDay(java.time.LocalDate.parse("2026-08-19"),
                        "coupangeats", "청년피자", com.discounttracker.history.DayState.PUBLISHED, null, 10000)),
                java.util.Map.of(java.time.LocalDate.parse("2026-08-19"), java.util.Set.of("coupangeats")));
        Offer offer = serviceWithHistory(List.of(rec("coupangeats", "청년피자", 10000, null, false)), brands,
                on("2026-08-20"), history).compare().get(0).offers().get(0);
        assertEquals(Boolean.FALSE, offer.isNew());
    }

    @Test
    void offersAreUnknownWhenHistoryIsEmpty() {
        String brands = """
                brands:
                  청년피자:
                    category: pizza
                """;
        Offer offer = serviceWithHistory(List.of(rec("coupangeats", "청년피자", 10000, null, false)), brands,
                on("2026-08-20"), com.discounttracker.history.OfferHistory.empty()).compare().get(0).offers().get(0);
        assertNull(offer.isNew());
    }

    /** KST 기준 그 날짜 정오를 가리키는 시계. */
    private Clock on(String date) {
        return Clock.fixed(Instant.parse(date + "T03:00:00Z"), SEOUL);
    }

    private OfferRecord rec(String platform, String brand, Integer amount,
                            String qualifier, boolean needsReview) {
        return OfferRecord.builder(platform, brand)
                .amount(amount)
                .qualifier(qualifier)
                .needsReview(needsReview)
                .offerType("discount")
                .rawText(amount == null ? "" : amount + "원")
                .capturedAt("2026-07-27T14:20:00+09:00")
                .screenshotPath("path.jpg")
                .soldOut(false)
                .build();
    }

    private OfferRecord recWithConditions(String platform, String brand, Integer amount,
                                          boolean needsReview, Integer minOrder, String conditions) {
        return OfferRecord.builder(platform, brand)
                .amount(amount)
                .needsReview(needsReview)
                .offerType("discount")
                .rawText(amount == null ? "" : amount + "원")
                .capturedAt("2026-07-29T18:00:00+09:00")
                .screenshotPath("path2.jpg")
                .minOrderAmount(minOrder)
                .conditions(conditions)
                .soldOut(false)
                .build();
    }

    @Test
    void groupsAliasesUnderCanonicalName() {
        var svc = serviceWith(
                List.of(rec("coupangeats", "멕시카나", 5000, null, false),
                        rec("yogiyo", "멕시카나치킨", 7000, "최대", true)),
                "brands:\n  멕시카나:\n    aliases: [멕시카나치킨]\n");
        List<BrandComparison> result = svc.compare();
        assertEquals(1, result.size());
        assertEquals("멕시카나", result.get(0).name());
        assertEquals(2, result.get(0).offers().size());
    }

    @Test
    void burgerKingPickupStaysSeparateFromDeliveryOnYogiyo() {
        // 실제 brands.yml. 포장이 늦게 캡처돼 별칭이었다면 배달 2,000원 칸을 덮었을 순서다(설계 581).
        var brands = new BrandCatalog(new org.springframework.core.io.ClassPathResource("brands.yml"));
        var banners = new BannerCatalog(
                new ByteArrayResource("banners: []".getBytes(StandardCharsets.UTF_8)), FIXED_TODAY, brands);
        var svc = new BrandComparisonService(repositoryWith(List.of(
                yogiyoRec("버거킹", 2000, 18000, "2026-08-05T09:00:00+09:00"),
                yogiyoRec("버거킹포장", 1000, 10000, "2026-08-05T11:00:00+09:00"))),
                brands, banners, FIXED_TODAY, null, "yogiyo", HistoryRepository.of(OfferHistory.empty()));
        List<BrandComparison> result = svc.compare();
        assertEquals(2, result.size(), "두 기록이 모두 읽혀야 한다");
        BrandComparison delivery = result.stream().filter(b -> b.name().equals("버거킹")).findFirst().orElseThrow();
        BrandComparison pickup = result.stream().filter(b -> b.name().equals("버거킹포장")).findFirst().orElseThrow();
        assertEquals(2000, delivery.offers().get(0).amount());
        assertEquals(1000, pickup.offers().get(0).amount());
        assertNotNull(delivery.links().get("yogiyo"));
        assertNotNull(pickup.links().get("yogiyo"));
    }

    private OfferRecord yogiyoRec(String brand, int amount, int minOrder, String capturedAt) {
        return OfferRecord.builder("yogiyo", brand)
                .amount(amount)
                .offerType("discount")
                .rawText(amount + "원")
                .capturedAt(capturedAt)
                .screenshotPath("path.jpg")
                .minOrderAmount(minOrder)
                .soldOut(false)
                .build();
    }

    @Test
    void statusConfirmedWhenAmountPresentAndNotReview() {
        var result = serviceWith(
                List.of(rec("baemin", "피자헛", 10000, null, false),
                        rec("yogiyo", "피자헛", 7000, "최대", true)),
                "brands: {}").compare();
        List<Offer> offers = result.get(0).offers();
        assertEquals(OfferStatus.CONFIRMED, offers.stream()
                .filter(o -> o.platform().equals("baemin")).findFirst().orElseThrow().status());
        assertEquals(OfferStatus.HELD, offers.stream()
                .filter(o -> o.platform().equals("yogiyo")).findFirst().orElseThrow().status());
    }

    @Test
    void serializesStatusAsLowercaseKey() {
        // 프론트가 "confirmed"/"held" 문자열을 그대로 쓰므로 enum 도입 후에도 유지돼야 한다.
        var result = serviceWith(
                List.of(rec("baemin", "피자헛", 10000, null, false)), "brands: {}").compare();
        assertEquals("confirmed", result.get(0).offers().get(0).statusKey());
    }

    @Test
    void maxConfirmedAmountIgnoresHeld() {
        var result = serviceWith(
                List.of(rec("baemin", "피자헛", 10000, null, false),
                        rec("yogiyo", "피자헛", 99000, "최대", true)),
                "brands: {}").compare();
        assertEquals(10000, result.get(0).maxConfirmedAmount());
    }

    @Test
    void sortsByMaxConfirmedDescending_confirmedlessGoLast() {
        var result = serviceWith(
                List.of(rec("baemin", "A브랜드", 4000, null, false),
                        rec("baemin", "B브랜드", 9000, null, false),
                        rec("yogiyo", "C브랜드", 8000, "최대", true)),
                "brands: {}").compare();
        assertEquals("B브랜드", result.get(0).name());
        assertEquals("A브랜드", result.get(1).name());
        assertEquals("C브랜드", result.get(2).name());
        assertNull(result.get(2).maxConfirmedAmount());
    }

    @Test
    void qualifiedAmountsDoNotFeedMaxConfirmed() {
        // "최대"는 최소주문금액을 채워야 나오는 상한액이라(화면 배지가
        // "불확정") 확정 정액과 같은 선에서 견줄 수 없다. 액면이 더 커도
        // 카드 대표 금액이 되면 안 된다.
        var result = serviceWith(
                List.of(rec("baemin", "브랜드", 3000, null, false),
                        rec("yogiyo", "브랜드", 8000, "최대", false)),
                "brands: {}").compare();
        assertEquals(3000, result.get(0).maxConfirmedAmount());
    }

    @Test
    void qualifiedOnlyBrandDoesNotOutrankAConfirmedOne() {
        // 불확정 8,000원이 확정 5,000원 위로 올라가면 카드 정렬이 거짓말을
        // 한다. 확정이 없는 브랜드는 확정 있는 브랜드 아래로 내려간다.
        var result = serviceWith(
                List.of(rec("yogiyo", "불확정만", 8000, "최대", false),
                        rec("baemin", "확정있음", 5000, null, false)),
                "brands: {}").compare();
        assertEquals("확정있음", result.get(0).name());
        assertEquals("불확정만", result.get(1).name());
    }

    @Test
    void menuLimitedOffersSortJustBelowFiveThousand() {
        // 열정국밥 배민 실측: 액면 14,000원이지만 메뉴 하나에만 쓴다.
        // 브랜드 전체에 걸리는 5,000원 일반 할인을 못 넘어야 한다.
        var result = serviceWith(
                List.of(rec("baemin", "메뉴한정", 14000, "특정메뉴", false),
                        rec("baemin", "일반할인", 5000, null, false)),
                "brands: {}").compare();
        assertEquals("일반할인", result.get(0).name());
        assertEquals("메뉴한정", result.get(1).name());
        assertEquals(4999, result.get(1).maxConfirmedAmount());
    }

    @Test
    void menuLimitedOffersStillOutrankSmallerGeneralDiscounts() {
        // 정렬에서 통째로 빼면 그 쿠폰밖에 없는 브랜드가 근거를 잃는다.
        var result = serviceWith(
                List.of(rec("baemin", "소액할인", 3000, null, false),
                        rec("baemin", "메뉴한정", 14000, "특정메뉴", false)),
                "brands: {}").compare();
        assertEquals("메뉴한정", result.get(0).name());
        assertEquals("소액할인", result.get(1).name());
    }

    @Test
    void menuLimitedFaceAmountStaysOnTheOffer() {
        // 정렬용 대체값이지 표시값이 아니다 — 칩엔 14,000원이 그대로 뜬다.
        var result = serviceWith(
                List.of(rec("baemin", "메뉴한정", 14000, "특정메뉴", false)),
                "brands: {}").compare();
        assertEquals(14000, result.get(0).offers().get(0).amount());
    }

    @Test
    void confirmedlessBrandsSortByHeldAmountDescending() {
        // held 작은 쪽을 먼저 넣어, 삽입 순서가 아니라 금액으로 정렬되는지 본다.
        // "최대"(CAPPED)를 그대로 쓴다 - 보류끼리는 다 미확정이라 액면으로 줄 세워도
        // 뜻이 어긋나지 않고, 빼면 이 세 줄이 전부 0으로 묶인다(2026-09-23 fix round 4).
        var result = serviceWith(
                List.of(rec("baemin", "확정브랜드", 5000, null, false),
                        rec("yogiyo", "held3000", 3000, "최대", true),
                        rec("yogiyo", "held8000", 8000, "최대", true)),
                "brands: {}").compare();
        assertEquals("확정브랜드", result.get(0).name());
        assertEquals("held8000", result.get(1).name());
        assertEquals("held3000", result.get(2).name());
    }

    @Test
    void heldRandomOfferGivesNoCeilingUnlikeHeldCapped() {
        // 뽑기는 금액이 아니다. 보류 천장이 "최대"를 받아들인다고 해서 "랜덤"까지
        // 받아들이면 안 된다 - 둘을 갈라 못박는다(2026-09-23 fix round 4).
        var result = serviceWith(
                List.of(rec("yogiyo", "랜덤보류", 9000, "랜덤", true),
                        rec("yogiyo", "상한보류", 3000, "최대", true)),
                "brands: {}").compare();
        assertNull(result.stream().filter(c -> c.name().equals("랜덤보류")).findFirst()
                .orElseThrow().maxHeldAmount());
        assertEquals(3000, result.stream().filter(c -> c.name().equals("상한보류")).findFirst()
                .orElseThrow().maxHeldAmount());
        assertEquals("상한보류", result.get(0).name());
    }

    @Test
    void confirmedSoldOutMenuOnlyRowSetsNoCeiling() {
        // 확정 특정메뉴라도 품절이면 4,999원을 안 낸다. 제외 축을 확실성보다 먼저 물면서
        // 확정 경로도 같이 바뀐 자리다(2026-09-23 fix round 4).
        var result = serviceWith(
                List.of(OfferRecord.builder("baemin", "품절브랜드")
                        .amount(14000)
                        .qualifier("특정메뉴")
                        .offerType("discount")
                        .rawText("14000원")
                        .capturedAt("2026-07-27T14:20:00+09:00")
                        .screenshotPath("path.jpg")
                        .soldOut(true)
                        .build()),
                "brands: {}").compare();
        assertEquals(1, result.size());
        assertNull(result.get(0).maxConfirmedAmount());
        assertNull(result.get(0).maxHeldAmount());
    }

    @Test
    void ownSoldOutMenuOnlyRowSetsNoCeiling() {
        // own에 품절인 특정메뉴 행이 4,999원 천장을 세우던 구멍. 제외 축을 확실성보다
        // 먼저 묻는다(2026-09-23 fix round 4). /api/test 픽스처로 실제로 들어온다.
        var result = serviceWith(
                List.of(OfferRecord.builder("own", "자사브랜드")
                        .amount(14000)
                        .qualifier("특정메뉴")
                        .offerType("discount")
                        .rawText("14000원")
                        .capturedAt("2026-07-27T14:20:00+09:00")
                        .screenshotPath("path.jpg")
                        .soldOut(true)
                        .build()),
                "brands: {}").compare();
        assertEquals(1, result.size());
        assertNull(result.get(0).maxConfirmedAmount());
        assertNull(result.get(0).maxHeldAmount());
    }

    @Test
    void dedupesSamePlatformOffersKeepingConfirmedThenLargerAmount() {
        var result = serviceWith(
                List.of(rec("baemin", "빽보이피자", 6000, null, false),
                        rec("baemin", "빽보이피자", 4000, null, false)),
                "brands: {}").compare();
        assertEquals(1, result.size());
        List<Offer> baemin = result.get(0).offers().stream()
                .filter(o -> o.platform().equals("baemin")).toList();
        assertEquals(1, baemin.size());
        assertEquals(6000, baemin.get(0).amount());
    }

    @Test
    void dedupePrefersMoreRecentConfirmedOverOlderLargerAmount() {
        // bhc 실측(2026-07-31): alias(대소문자 "bhc"/"BHC")로 묶인 두
        // 레코드 중 옛날 리스트 캡처(3,500원, 2026-07-27)가 방금 상세를
        // 확인한 새 레코드(3,000원, 2026-07-31)보다 금액이 커서, 예전
        // "금액 큰 쪽" 규칙이면 새로 확인한 최소주문금액이 통째로 묻혔다.
        var result = serviceWith(
                List.of(
                        rec("baemin", "브랜드", 3500, null, false),
                        recWithConditions("baemin", "브랜드", 3000, false, 18000, null)),
                "brands: {}").compare();
        Offer offer = result.get(0).offers().get(0);
        assertEquals(3000, offer.amount());
        assertEquals(18000, offer.minOrderAmount());
    }

    @Test
    void dedupePrefersConfirmedOverLargerHeld() {
        var result = serviceWith(
                List.of(rec("baemin", "브랜드", 99000, "최대", true),
                        rec("baemin", "브랜드", 3000, null, false)),
                "brands: {}").compare();
        List<Offer> offers = result.get(0).offers();
        assertEquals(1, offers.size());
        assertEquals(3000, offers.get(0).amount());
        assertEquals(OfferStatus.CONFIRMED, offers.get(0).status());
    }

    @Test
    void dedupeMergesLoserDetailFieldsOntoWinnerWhenAmountMatches() {
        // 확정으로 이긴 오퍼 자체엔 상세가 없고, 나중에 재확인하며 조건만
        // 캡처한(needs_review) 오퍼가 진 경우 — 같은 금액이면 같은 쿠폰의
        // 재확인일 가능성이 크므로 그 조건을 버리면 안 된다.
        var result = serviceWith(
                List.of(
                        rec("ddangyo", "브랜드", 5000, "최대", false),
                        recWithConditions("ddangyo", "브랜드", 5000, true, null, "메뉴 한정 쿠폰")),
                "brands: {}").compare();
        Offer offer = result.get(0).offers().get(0);
        assertEquals(5000, offer.amount());
        assertEquals(OfferStatus.CONFIRMED, offer.status());
        assertEquals("메뉴 한정 쿠폰", offer.conditions());
    }

    @Test
    void dedupeDoesNotMergeLoserDetailWhenAmountsDiffer() {
        // 훌랄라참숯바베큐치킨 실측(2026-07-31): 땡겨요의 확정 5,000원
        // 오퍼(전체 메뉴)와 다른 needs_review 12,100원 오퍼(순살 참숯구이
        // 한정 쿠폰)는 금액이 달라 서로 다른 쿠폰이다. 조건을 섞어 붙이면
        // 5,000원 오퍼가 그 메뉴로 한정된 것처럼 잘못 보인다.
        var result = serviceWith(
                List.of(
                        rec("ddangyo", "브랜드", 5000, "최대", false),
                        recWithConditions("ddangyo", "브랜드", 12100, true, null, "메뉴 한정 쿠폰")),
                "brands: {}").compare();
        Offer offer = result.get(0).offers().get(0);
        assertEquals(5000, offer.amount());
        assertEquals(OfferStatus.CONFIRMED, offer.status());
        assertNull(offer.conditions());
    }

    @Test
    void dedupeMergesLoserDetailWhenLoserAmountIsUnknown() {
        // 꾸브라꼬숯불치킨 실측(2026-07-31): 자동 매칭에 실패해 amount를
        // 비워 두고 conditions에 원문만 남긴 기록은 "다른 쿠폰"이라고
        // 단정할 근거가 없다 — 병합을 막으면 상세를 확인하려 시도했다는
        // 사실 자체가 사라진다.
        var result = serviceWith(
                List.of(
                        rec("ddangyo", "브랜드", 6000, "최대", false),
                        recWithConditions("ddangyo", "브랜드", null, true, null, "쿠폰 2종 - 자동 매칭 안 됨")),
                "brands: {}").compare();
        Offer offer = result.get(0).offers().get(0);
        assertEquals(6000, offer.amount());
        assertEquals(OfferStatus.CONFIRMED, offer.status());
        assertEquals("쿠폰 2종 - 자동 매칭 안 됨", offer.conditions());
    }

    @Test
    void dedupeKeepsWinnerDetailWhenWinnerAlreadyHasIt() {
        var result = serviceWith(
                List.of(
                        recWithConditions("ddangyo", "브랜드", 7000, false, 22000, "1일 1회"),
                        recWithConditions("ddangyo", "브랜드", 3000, true, 10000, "다른 조건")),
                "brands: {}").compare();
        Offer offer = result.get(0).offers().get(0);
        assertEquals(7000, offer.amount());
        assertEquals(22000, offer.minOrderAmount());
        assertEquals("1일 1회", offer.conditions());
    }

    @Test
    void cheongnyeonBunsikWithoutLinkStillShowsOnDdangyo() throws Exception {
        String yaml = new String(new org.springframework.core.io.ClassPathResource("brands.yml")
                .getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        OfferRecord record = OfferRecord.builder("ddangyo", "청년분식")
                .amount(5000)
                .needsReview(false)
                .offerType("discount")
                .rawText("5,000원 할인")
                .capturedAt("2026-07-27T14:20:00+09:00")
                .screenshotPath("p.jpg")
                .minOrderAmount(14000)
                .soldOut(false)
                .build();
        var result = serviceWith(List.of(record), yaml).compare();
        assertEquals(1, result.size());
        Offer offer = result.get(0).offers().get(0);
        assertEquals("청년분식", result.get(0).brand().name());
        assertEquals(5000, offer.amount());
        assertEquals(14000, offer.minOrderAmount());
    }

    @Test
    void carriesDetailFieldsThroughToOffer() {
        // 상세 패널이 읽는 값 — 서비스는 해석하지 않고 그대로 흘려보낸다.
        OfferRecord detailed = OfferRecord.builder("yogiyo", "굽네치킨")
                .amount(7000)
                .qualifier("최대")
                .needsReview(true)
                .offerType("discount")
                .rawText("최대 7,000원 할인")
                .capturedAt("2026-07-27T14:25:00+09:00")
                .screenshotPath("x.jpg")
                .minOrderAmount(15000)
                .tiers(List.of(new DiscountTier(15000, 3000, null, null, null, null, null)))
                .conditions("1일 1회")
                .expiresAt("2026-08-31")
                .badge("선착순 품절")
                .soldOut(true)
                .build();
        Offer offer = serviceWith(List.of(detailed), "brands: {}")
                .compare().get(0).offers().get(0);
        assertEquals(15000, offer.minOrderAmount());
        assertEquals("1일 1회", offer.conditions());
        assertEquals(3000, offer.tiers().get(0).amount());
        assertEquals("2026-07-27T14:25:00+09:00", offer.capturedAt());
        assertEquals("2026-08-31", offer.expiresAt());
        assertEquals("선착순 품절", offer.badge());
        assertEquals(true, offer.soldOut());
    }

    @Test
    void carriesTierModeThroughToOffer() {
        // 프론트가 "겹치는 쿠폰이 더 있다"(+a 표시)를 판단하는 근거라
        // 응답까지 그대로 나가야 한다.
        OfferRecord cumulative = OfferRecord.builder("yogiyo", "굽네치킨")
                .amount(5250)
                .qualifier("최적")
                .offerType("discount")
                .rawText("최적 5,250원")
                .capturedAt("2026-07-31T10:00:00+09:00")
                .screenshotPath("x.jpg")
                .tierMode("cumulative")
                .tiers(List.of( new DiscountTier(17000, 4000, null, null, null, null, null), new DiscountTier(25000, 1250, 5, 3000, null, null, null)))
                .soldOut(false)
                .build();
        Offer offer = serviceWith(List.of(cumulative), "brands: {}")
                .compare().get(0).offers().get(0);
        assertEquals("cumulative", offer.tierMode());
        assertEquals(5250, offer.amount());
        assertEquals(3000, offer.tiers().get(1).cap());
    }

    @Test
    void exposesCategoryAndLinksFromCatalog() {
        var result = serviceWith(
                List.of(rec("ddangyo", "BBQ", 4000, "최대", false)),
                """
                brands:
                  BBQ:
                    category: chicken
                    links:
                      ddangyo: https://example.test/bbq
                      baemin: https://s.baemin.com/bbq
                """).compare();
        assertEquals(Category.CHICKEN, result.get(0).brand().category());
        assertEquals("chicken", result.get(0).categoryKey());
        assertEquals("https://example.test/bbq", result.get(0).links().get("ddangyo"));
        assertEquals("https://s.baemin.com/bbq", result.get(0).links().get("baemin"));
    }

    @Test
    void brandMissingFromCatalogHasNullCategoryAndNoLinks() {
        // brands.yml에 아직 안 넣은 브랜드도 화면에는 떠야 한다(카테고리만 비어 있음).
        var result = serviceWith(
                List.of(rec("baemin", "신규브랜드", 5000, null, false)), "brands: {}").compare();
        assertEquals("신규브랜드", result.get(0).name());
        assertNull(result.get(0).categoryKey());
        assertTrue(result.get(0).links().isEmpty());
    }

    // --- 종료일 만료 (ADR-008) ---

    /** 종료일·캡처시각을 지정하는 레코드. */
    private OfferRecord recExpiring(String platform, String brand, Integer amount,
                                    String expiresAt, String capturedAt) {
        return OfferRecord.builder(platform, brand)
                .amount(amount)
                .offerType("discount")
                .rawText(amount + "원")
                .capturedAt(capturedAt)
                .screenshotPath("path.jpg")
                .expiresAt(expiresAt)
                .soldOut(false)
                .build();
    }

    @Test
    void keepsOfferOnDayBeforeExpiry() {
        var result = serviceWith(
                List.of(recExpiring("baemin", "브랜드", 5000, "2026-08-31", "2026-08-01T10:00:00+09:00")),
                "brands: {}", on("2026-08-30")).compare();
        assertEquals(1, result.size());
    }

    @Test
    void keepsOfferOnItsExpiryDate() {
        // "~2026.08.31 사용가능"은 그 날 자정까지 쓸 수 있다는 뜻이다.
        var result = serviceWith(
                List.of(recExpiring("baemin", "브랜드", 5000, "2026-08-31", "2026-08-01T10:00:00+09:00")),
                "brands: {}", on("2026-08-31")).compare();
        assertEquals(1, result.size());
        assertEquals(5000, result.get(0).offers().get(0).amount());
    }

    @Test
    void dropsOfferAfterExpiryDate() {
        var result = serviceWith(
                List.of(recExpiring("baemin", "브랜드", 5000, "2026-08-31", "2026-08-01T10:00:00+09:00")),
                "brands: {}", on("2026-09-01")).compare();
        assertTrue(result.isEmpty(), "종료일 다음 날이면 오퍼가 남지 않는다");
    }

    @Test
    void keepsOfferWithoutExpiryDate() {
        // 원장 대부분이 종료일 미확인이다. 모른다는 것과 끝났다는 것은 다르다.
        var result = serviceWith(
                List.of(recExpiring("baemin", "브랜드", 5000, null, "2026-08-01T10:00:00+09:00")),
                "brands: {}", on("2027-01-01")).compare();
        assertEquals(1, result.size());
    }

    @Test
    void keepsOfferWithMalformedExpiryDate() {
        // 판독이 잘못됐다고 살아 있을지 모르는 할인을 조용히 감추지 않는다.
        var result = serviceWith(
                List.of(recExpiring("baemin", "브랜드", 5000, "8월 말까지", "2026-08-01T10:00:00+09:00")),
                "brands: {}", on("2027-01-01")).compare();
        assertEquals(1, result.size());
    }

    @Test
    void expiredOfferIsExcludedFromBrandMaxAmount() {
        // 사라진 오퍼의 금액이 카드 대표값에 남으면 정렬이 거짓말을 한다.
        var result = serviceWith(
                List.of(recExpiring("baemin", "브랜드", 7000, "2026-08-31", "2026-08-01T10:00:00+09:00"),
                        recExpiring("yogiyo", "브랜드", 3000, null, "2026-08-01T10:00:00+09:00")),
                "brands: {}", on("2026-09-01")).compare();
        assertEquals(1, result.size());
        assertEquals(1, result.get(0).offers().size());
        assertEquals(3000, result.get(0).maxConfirmedAmount());
    }

    @Test
    void expiredWinnerDoesNotTakeLiveOfferWithIt() {
        // 중복 정리를 먼저 하면 만료된 5,000원이 최신이라 승자가 되고, 그 뒤
        // 제외되면서 아직 살아 있는 3,000원까지 사라진다. 그래서 조립 전에
        // 걸러낸다.
        var result = serviceWith(
                List.of(recExpiring("baemin", "브랜드", 5000, "2026-08-31", "2026-08-04T10:00:00+09:00"),
                        recExpiring("baemin", "브랜드", 3000, null, "2026-07-20T10:00:00+09:00")),
                "brands: {}", on("2026-09-01")).compare();
        assertEquals(1, result.size());
        assertEquals(1, result.get(0).offers().size());
        assertEquals(3000, result.get(0).offers().get(0).amount());
    }

    @Test
    void brandDisappearsWhenAllItsOffersExpired() {
        // 살아 있는 오퍼가 하나도 없으면 카드 자체가 응답에서 빠진다.
        // 원장에 없는 브랜드가 안 보이는 것과 같은 동작이다.
        var result = serviceWith(
                List.of(recExpiring("baemin", "브랜드", 5000, "2026-08-31", "2026-08-01T10:00:00+09:00"),
                        recExpiring("yogiyo", "브랜드", 3000, "2026-08-02", "2026-08-01T10:00:00+09:00")),
                "brands: {}", on("2026-09-01")).compare();
        assertTrue(result.isEmpty());
    }

    // --- 구간별 만료 (ADR-008) ---

    private DiscountTier tier(Integer minOrder, Integer amount, String expiresAt) {
        return new DiscountTier(minOrder, amount, null, null, null, null, expiresAt);
    }

    private DiscountTier soldOutTier(Integer minOrder, Integer amount) {
        return new DiscountTier(minOrder, amount, null, null, null, true, null);
    }

    private OfferRecord recWithTiers(String platform, String brand, Integer amount,
                                     String expiresAt, List<DiscountTier> tiers) {
        return OfferRecord.builder(platform, brand)
                .amount(amount)
                .offerType("discount")
                .rawText(amount + "원")
                .capturedAt("2026-08-01T10:00:00+09:00")
                .screenshotPath("path.jpg")
                .tiers(tiers)
                .expiresAt(expiresAt)
                .soldOut(false)
                .build();
    }

    @Test
    void keepsOfferWhenOnlySomeTiersExpired() {
        // 청년피자 땡겨요: 상시 5,000원과 하루짜리 청피데이 9,000원이 한
        // 레코드에 같이 있다. 청피데이가 끝나도 상시는 살아 있어야 한다.
        var result = serviceWith(
                List.of(recWithTiers("ddangyo", "청년피자", 9000, null,
                        List.of(tier(15000, 5000, null), tier(15000, 9000, "2026-08-05")))),
                "brands: {}", on("2026-08-06")).compare();
        assertEquals(1, result.size());
        Offer offer = result.get(0).offers().get(0);
        assertEquals(1, offer.tiers().size(), "만료된 구간은 상세에서 빠진다");
        assertEquals(5000, offer.tiers().get(0).amount());
        assertEquals(5000, offer.amount(), "대표 금액도 남은 구간에 맞춰 내려간다");
    }

    @Test
    void dropsOfferWhenEveryTierExpired() {
        var result = serviceWith(
                List.of(recWithTiers("ddangyo", "청년피자", 9000, null,
                        List.of(tier(15000, 5000, "2026-08-04"), tier(15000, 9000, "2026-08-05")))),
                "brands: {}", on("2026-08-06")).compare();
        assertTrue(result.isEmpty());
    }

    @Test
    void tierWithoutOwnExpiryFollowsRecordExpiry() {
        // 구간별 종료일은 "이 구간만 따로 끝날 때" 채운다. 비어 있으면
        // 쿠폰 전체와 같은 날 끝난다는 뜻이다.
        var result = serviceWith(
                List.of(recWithTiers("ddangyo", "브랜드", 9000, "2026-08-05",
                        List.of(tier(15000, 5000, null), tier(15000, 9000, null)))),
                "brands: {}", on("2026-08-06")).compare();
        assertTrue(result.isEmpty());
    }

    @Test
    void tierOutlivingRecordKeepsOfferAlive() {
        // 레코드 종료일이 지나도 그보다 늦게 끝나는 구간이 있으면 오퍼는 산다.
        var result = serviceWith(
                List.of(recWithTiers("ddangyo", "브랜드", 9000, "2026-08-05",
                        List.of(tier(15000, 5000, "2026-09-30"), tier(15000, 9000, null)))),
                "brands: {}", on("2026-08-06")).compare();
        assertEquals(1, result.size());
        assertEquals(1, result.get(0).offers().get(0).tiers().size());
        assertEquals(5000, result.get(0).offers().get(0).amount());
    }

    @Test
    void expiredTierLowersBrandMaxAmountAndSortOrder() {
        var result = serviceWith(
                List.of(recWithTiers("ddangyo", "구간만료", 9000, null,
                                List.of(tier(15000, 5000, null), tier(15000, 9000, "2026-08-05"))),
                        rec("baemin", "그냥7000", 7000, null, false)),
                "brands: {}", on("2026-08-06")).compare();
        assertEquals("그냥7000", result.get(0).name(), "9,000이 5,000으로 내려가 순서가 바뀐다");
        assertEquals(5000, result.get(1).maxConfirmedAmount());
    }

    @Test
    void keepsRepresentativeAmountWhenSurvivingTierIsLarger() {
        // 배민 도미노피자 픽스처: 일반 4,000원(12-30)과 멤버십 7,500원(12-31)이
        // 구간으로 함께 있고 대표값은 일반가 4,000원이다. 일반 구간이 끝나 남은
        // 게 멤버십 7,500원뿐이어도 대표값을 그리로 올리면 안 된다 — 멤버십
        // 조건은 구간에 실려 있지 않아 API가 판단할 수 없다.
        var result = serviceWith(
                List.of(recWithTiers("baemin", "도미노피자", 4000, "2026-12-31",
                        List.of(tier(18900, 4000, "2026-12-30"), tier(null, 7500, "2026-12-31")))),
                "brands: {}", on("2026-12-31")).compare();
        Offer offer = result.get(0).offers().get(0);
        assertEquals(1, offer.tiers().size());
        assertEquals(7500, offer.tiers().get(0).amount());
        assertEquals(4000, offer.amount(), "남은 구간이 더 커도 대표값은 올리지 않는다");
    }

    @Test
    void soldOutTierNeverBecomesRepresentativeAmount() {
        // 쿠팡이츠 메가MGC커피 실측(2026-08-03): 20,000원 구간이 품절이라
        // 원장이 대표값을 6,000원으로 넣었다. 만료 계산이 이걸 되돌리면 안 된다.
        var result = serviceWith(
                List.of(recWithTiers("coupangeats", "메가MGC커피", 6000, null,
                        List.of(soldOutTier(16000, 20000), tier(16000, 6000, null),
                                tier(16000, 3000, null)))),
                "brands: {}", on("2026-08-06")).compare();
        assertEquals(6000, result.get(0).offers().get(0).amount());
        assertEquals(3, result.get(0).offers().get(0).tiers().size(), "품절 구간은 만료가 아니라 그대로 있다");
    }

    // Task 8: 구조 칸(amount:)을 쓰는 모양이다. 오퍼로 설 때 읽는 칸은
    // amount:/minOrder:/targeted:/firstCome:/opensAt: 뿐이고, 화면 문구(기간 등)는 서버가 만든다.
    private static final String BANNER_YAML = """
            banners:
              - id: goobne-20260817
                brand: goobne
                platform: yogiyo
                url: https://example.test/a
                amount: {won: 6500}
                opensAt: "15:00"
                minOrder: 25000
                startsAt: '2026-08-17T00:00:00'
                endsAt: '2026-08-23T23:59:59'
              - id: allapps-20260817
                platform: baemin
                url: https://example.test/b
                amount: {won: 5000}
                startsAt: '2026-08-17T00:00:00'
                endsAt: '2026-08-23T23:59:59'
              - id: rate-20260817
                brand: BBQ
                platform: baemin
                url: https://example.test/c
                amount: {percent: 30}
                startsAt: '2026-08-17T00:00:00'
                endsAt: '2026-08-23T23:59:59'
              - id: random-20260817
                brand: 두찜
                platform: coupangeats
                url: https://example.test/d
                amount: {won: [3000, 8000], random: true}
                startsAt: '2026-08-17T00:00:00'
                endsAt: '2026-08-23T23:59:59'
            """;

    @Test
    void marksBannerWithAnUpperBoundAsMaxNotConfirmed() {
        // 랜덤 쿠폰(3,000~8,000원)은 상한만 정해져 있다. 표식까지 확정으로 굳으면
        // 상한이 확정 금액으로 서서 카드 대표값과 "최고 할인"이 8,000원을 약속한다 —
        // 3,000원을 받을 수도 있는데.
        String brands = """
                brands:
                  두찜:
                    category: chicken
                """;
        BrandComparison card = serviceWith(List.of(), brands, on("2026-08-20"), BANNER_YAML)
                .compare().stream()
                .filter(c -> c.brand().name().equals("두찜"))
                .findFirst().orElseThrow();

        Offer offer = card.offers().get(0);
        assertEquals(8000, offer.amount());
        // 원장 오퍼와 같은 말을 쓴다. 구조 필드(amount.random)가 "랜덤"을 낸다(2026-09-18).
        assertEquals("랜덤", offer.qualifier());
        // "랜덤"은 확정 천장에 안 들어간다(OfferComparison.comparisonAmount).
        assertNull(card.maxConfirmedAmount());
    }

    @Test
    void aBundleBannerPutsAnOfferOnEveryBrandWithItsOwnAmount() {
        // 2026-09-19: 노모어·푸라닭 묶음에서 푸라닭 오퍼가 안 섰고 노모어는 랜덤이 아니라
        // 불확정으로 떴다. 브랜드마다 제 금액으로, 표식은 랜덤.
        //
        // Task 6이 group:으로 묶은 배너를 구성원 단위로 펼친다(BannerCatalog.activeMembers) -
        // 옛 brands:[...] 나열식 묶음 대신 이 모양을 쓴다. 랜덤 표식은 구조 필드
        // (amount.random)가 낸다 - 문구에 "랜덤"이 없어도 선다(Task 8, extra: 랜덤
        // 땜질을 걷어낸다).
        String brands = """
                brands:
                  노모어피자:
                    category: pizza
                  푸라닭:
                    category: chicken
                """;
        String yaml = """
                banners:
                  - id: coupangeats-weekly-nomore-20260919
                    group: g1
                    brand: 노모어피자
                    platform: coupangeats
                    url: https://example.test/hub
                    amount: {won: [null, 10000], random: true}
                    startsAt: '2026-09-19T00:00:00'
                    endsAt: '2026-09-19T23:59:59'
                  - id: coupangeats-weekly-puradak-20260919
                    group: g1
                    brand: 푸라닭
                    platform: coupangeats
                    url: https://example.test/hub
                    amount: {won: [null, 8000], random: true}
                    startsAt: '2026-09-19T00:00:00'
                    endsAt: '2026-09-19T23:59:59'
                """;
        List<BrandComparison> cards = serviceWith(List.of(), brands, on("2026-09-19"), yaml).compare();
        Offer nomore = cards.stream().filter(c -> c.brand().name().equals("노모어피자")).findFirst().orElseThrow().offers().get(0);
        Offer puradak = cards.stream().filter(c -> c.brand().name().equals("푸라닭")).findFirst().orElseThrow().offers().get(0);
        assertEquals(10000, nomore.amount());
        assertEquals(8000, puradak.amount());
        assertEquals("랜덤", nomore.qualifier());
        assertEquals("랜덤", puradak.qualifier());
    }

    @Test
    void aBuyGetBannerStandsAsAWordOfferOutsideTheCeiling() {
        // 2026-10-11 사용자: 1+1 행사를 카드 오퍼로 띄운다. 금액이 없어 할인액 비교에는 안 든다.
        String brands = """
                brands:
                  KFC:
                    category: burger
                """;
        String yaml = """
                banners:
                  - id: kfc-own-1plus1-20261011
                    brand: KFC
                    platform: own
                    url: https://www.kfckorea.com/promotion/promotionList/detail/955
                    amount: {buy: 1, get: 1, item: 징거버거}
                    startsAt: '2026-10-11T00:00:00'
                    endsAt: '2026-10-12T23:59:59'
                """;
        List<BrandComparison> cards = serviceWith(List.of(), brands, on("2026-10-11"), yaml).compare();
        BrandComparison kfc = cards.stream().filter(c -> c.brand().name().equals("KFC")).findFirst().orElseThrow();
        Offer offer = kfc.offers().get(0);
        assertEquals(15000, offer.amount());
        assertEquals("징거버거 1+1", offer.rawText());
        assertEquals(com.discounttracker.offer.AmountKind.BUNDLE, offer.kind());
        // 정렬 천장에는 15,000으로 든다(목록 위로). 최고 할인 후보는 아니다.
        assertEquals(15000, kfc.maxConfirmedAmount());
        assertFalse(com.discounttracker.offer.OfferComparison.isBestCandidate(
                offer.certainty(), offer.kind(), offer.soldOut(), offer.platform()));
    }

    @Test
    void aRandomOfferStandsBesideTheFixedOfferOfTheSameApp() {
        // 2026-09-20: 노모어피자 쿠팡이츠 확정 5,000과 랜덤 상한 10,000이 같은 자리를 다퉈 랜덤이 사라졌다.
        String brands = """
                brands:
                  노모어피자:
                    category: pizza
                """;
        List<OfferRecord> records = List.of(
                rec("coupangeats", "노모어피자", 5000, null, false),
                rec("coupangeats", "노모어피자", 10000, "랜덤", false));
        BrandComparison card = serviceWith(records, brands)
                .compare().stream().filter(c -> c.brand().name().equals("노모어피자")).findFirst().orElseThrow();
        assertEquals(2, card.offers().size());
        assertEquals(5000, card.maxConfirmedAmount());   // 랜덤은 정렬에 안 든다
    }

    @Test
    void yogiyoOffersWithoutABrandLinkAreHidden() {
        // 2026-09-21: 토핑몬스터피자 요기요 칩을 누르면 앱만 켜졌다 — brands.yml에 요기요 링크가 없어서.
        String brands = """
                brands:
                  토핑몬스터피자TMPPIZZA:
                    category: pizza
                  푸라닭:
                    category: chicken
                    links:
                      yogiyo: yogiyolink://push.page/franchise?fr_id=75
                """;
        List<OfferRecord> records = List.of(
                rec("yogiyo", "토핑몬스터피자TMPPIZZA", 9250, null, false),
                rec("yogiyo", "푸라닭", 5000, null, false));
        BrandCatalog catalog = new BrandCatalog(new ByteArrayResource(brands.getBytes(StandardCharsets.UTF_8)));
        BannerCatalog none = new BannerCatalog(new ByteArrayResource("banners: []".getBytes(StandardCharsets.UTF_8)),
                Clock.systemDefaultZone(), catalog);
        var svc = new BrandComparisonService(repositoryWith(records), catalog, none, Clock.systemDefaultZone(), null, "yogiyo", HistoryRepository.of(OfferHistory.empty()));
        List<String> names = svc.compare().stream().map(c -> c.brand().name()).toList();
        assertEquals(List.of("푸라닭"), names);
    }

    @Test
    void putsTodaysBannerOnTheBrandCardAsAnOffer() {
        // 배너에 올린 순간 그 브랜드 카드에도 떠야 한다 — 실제로 받을 수
        // 있는 할인인데 원장(캡처)에는 안 잡힌다.
        String brands = """
                brands:
                  굽네치킨:
                    category: chicken
                    aliases: [goobne]
                """;
        BrandComparison card = serviceWith(List.of(), brands, on("2026-08-20"), BANNER_YAML)
                .compare().stream()
                .filter(c -> c.brand().name().equals("굽네치킨"))
                .findFirst().orElseThrow();

        Offer offer = card.offers().get(0);
        assertEquals(6500, offer.amount());
        // 확정 오퍼는 이제 qualifier가 없다 — 배너 출처는 fromBanner가 이미 답한다(Task 8).
        // 쿠폰을 겹친 사다리(옛 "최적")는 구조 칸에 대응이 없어 더는 만들지 않는다.
        assertNull(offer.qualifier());
        assertTrue(offer.fromBanner());
        assertNull(offer.tierMode());
        assertNull(offer.tiers());
        assertEquals("2026-08-23", offer.expiresAt());
        // 적어둔 최소주문금액이 조건으로 함께 들어가야 상세가 "미확인"으로
        // 남지 않는다.
        assertEquals(25000, offer.minOrderAmount());
        // 기간 문구가 사라지면 아무 때나 받는 할인으로 읽힌다. 문구는 opensAt 칸에서 서버가 만든다.
        assertEquals("매일 오후 3시 오픈", offer.badge());
    }

    @Test
    void bannerOfferCarriesItsStartAsFirstSeen() {
        // 2026-10-09: 배너 오퍼의 firstSeenAt이 null이라 그날 시작한 배너가 신규로 안 잡혔다.
        String brands = """
                brands:
                  굽네치킨:
                    category: chicken
                    aliases: [goobne]
                """;
        Offer offer = serviceWith(List.of(), brands, on("2026-08-20"), BANNER_YAML)
                .compare().stream()
                .filter(c -> c.brand().name().equals("굽네치킨"))
                .findFirst().orElseThrow().offers().get(0);
        assertEquals("2026-08-17T00:00+09:00", offer.firstSeenAt());
    }

    @Test
    void noOfferCarriesACapturedAtLaterThanNow() {
        // #285: 배너 오퍼가 오늘 23:59:59를 capturedAt에 받아 낮 12시 응답에 미래 시각이 나갔다.
        // 어느 경로로 만든 오퍼든 본 시각이 지금보다 뒤일 수는 없다.
        Clock clock = on("2026-08-20");
        OfferRecord ledger = OfferRecord.builder("baemin", "굽네치킨")
                .amount(3000).offerType("discount").rawText("3000원")
                .capturedAt("2026-08-19T10:00:00+09:00").screenshotPath("x.jpg").soldOut(false).build();
        List<Offer> offers = serviceWith(List.of(ledger), """
                brands:
                  굽네치킨:
                    category: chicken
                    aliases: [goobne]
                """, clock, BANNER_YAML)
                .compare().stream().flatMap(c -> c.offers().stream()).toList();
        assertTrue(offers.stream().anyMatch(Offer::fromBanner), "배너 오퍼가 없으면 이 검사는 아무것도 보지 않는다");
        for (Offer o : offers) {
            if (o.capturedAt() != null) {
                assertFalse(java.time.OffsetDateTime.parse(o.capturedAt()).toInstant().isAfter(clock.instant()),
                        o.capturedAt());
            }
            if (o.fromBanner()) {
                assertNull(o.capturedAt());
                assertEquals("2026-08-20", o.capturedOn());
            }
        }
    }

    @Test
    void coupangeatsLedgerOfferLinkReachesTheResponseAsIs() {
        // 웹 offerLink가 쿠팡이츠 사람 링크를 그대로 쓴다. API가 link를 바꾸거나
        // 버리면 웹은 허브 링크로 내려가고 화면에서는 티가 나지 않는다.
        String brands = """
                brands:
                  청년피자:
                    category: pizza
                """;
        for (String link : List.of("https://share.coupangeats.com/test", "coupangeats://test")) {
            OfferRecord record = OfferRecord.builder("coupangeats", "청년피자")
                    .amount(10000)
                    .offerType("discount")
                    .rawText("10000원")
                    .capturedAt("2026-07-27T14:20:00+09:00")
                    .screenshotPath("path.jpg")
                    .soldOut(false)
                    .link(link)
                    .build();
            Offer offer = serviceWith(List.of(record), brands).compare().get(0).offers().get(0);
            assertEquals(link, offer.link());
            assertFalse(offer.fromBanner());
            assertEquals(LinkSource.RECORD, offer.linkSource(), "쿠팡이츠는 링크 필터 대상이 아니다");
        }
    }

    @Test
    void bannerOfferCarriesItsOwnLinkAndLeavesBrandLinksAlone() {
        // 배너의 url은 그 행사로 가는 딜링크다. 배너에서 세운 오퍼가
        // 그걸 안 들고 가면, 화면엔 배너에서 온 금액이 찍히는데 누르면
        // 브랜드 일반 링크로 간다 — 금액과 가는 곳이 어긋난다.
        String brands = """
                brands:
                  굽네치킨:
                    category: chicken
                    aliases: [goobne]
                    links:
                      yogiyo: https://example.test/brand-yogiyo
                """;
        BrandComparison card = serviceWith(List.of(), brands, on("2026-08-20"), BANNER_YAML)
                .compare().stream()
                .filter(c -> c.brand().name().equals("굽네치킨"))
                .findFirst().orElseThrow();

        assertEquals("https://example.test/a", card.offers().get(0).link());
        assertEquals(LinkSource.BANNER, card.offers().get(0).linkSource());
        // 브랜드 링크는 그대로다. 배너가 끝나도 남아 있어야 하고,
        // 배너와 무관한 다른 오퍼 칩까지 행사로 끌려가면 안 된다.
        assertEquals("https://example.test/brand-yogiyo", card.links().get("yogiyo"));
    }

    @Test
    void bannerDoesNotHandItsLinkToTheOfferItBeats() {
        // 배너가 같은 앱의 원장 오퍼를 이기면 하나만 남는다. 그때
        // 이긴 쪽(배너)의 링크만 가지 미끌리면 된다 — 진 쪽 링크를
        // 끌어오면 배너 금액에 엉뚝한 행사가 붙는다.
        String brands = """
                brands:
                  굽네치킨:
                    category: chicken
                    aliases: [goobne]
                """;
        OfferRecord older = rec("yogiyo", "굽네치킨", 3000, null, false);
        BrandComparison card = serviceWith(List.of(older), brands, on("2026-08-20"), BANNER_YAML)
                .compare().stream()
                .filter(c -> c.brand().name().equals("굽네치킨"))
                .findFirst().orElseThrow();

        Offer offer = card.offers().get(0);
        assertEquals(6500, offer.amount());
        assertEquals("https://example.test/a", offer.link());
    }

    @Test
    void soldOutBannerStandsAsASoldOutOffer() {
        // 다 나간 배너는 내리지 않고 품절로 남긴다 — 사라지면 "원래
        // 없었나" 싶고, 남아 있으면 "오늘은 늦었다"가 읽힌다. 오퍼로도
        // 품절이어야 카드에서 취소선이 그어지고 최고 할인 후보에서 빠진다.
        String brands = """
                brands:
                  굽네치킨:
                    category: chicken
                    aliases: [goobne]
                """;
        String yaml = """
                banners:
                  - id: goobne-soldout
                    brand: goobne
                    platform: yogiyo
                    url: https://example.test/a
                    amount: {won: 6000}
                    firstCome: issue
                    soldOut: true
                    startsAt: '2026-08-20T00:00:00'
                    endsAt: '2026-08-20T23:59:59'
                """;
        Offer offer = serviceWith(List.of(), brands, on("2026-08-20"), yaml)
                .compare().stream()
                .filter(c -> c.brand().name().equals("굽네치킨"))
                .findFirst().orElseThrow()
                .offers().get(0);

        assertEquals(6000, offer.amount());
        assertTrue(offer.soldOut());
    }

    @Test
    void soldOutOnMarksOnlyThatDay() {
        // 선착순은 매일 다시 풀린다. soldOut을 켜 두면 다음 날 아침에도
        // 매진으로 떠서, 늦지 않았는데 늦었다고 말한다.
        String brands = """
                brands:
                  굽네치킨:
                    category: chicken
                    aliases: [goobne]
                """;
        String yaml = """
                banners:
                  - id: goobne-daily
                    brand: goobne
                    platform: yogiyo
                    url: https://example.test/a
                    amount: {won: 6000}
                    firstCome: issue
                    soldOutOn: 2026-08-20
                    startsAt: '2026-08-19T00:00:00'
                    endsAt: '2026-08-21T23:59:59'
                """;

        assertTrue(offerOf(brands, yaml, "2026-08-20").soldOut(), "그날은 매진");
        assertFalse(offerOf(brands, yaml, "2026-08-21").soldOut(), "다음 날은 다시 풀린다");
        assertFalse(offerOf(brands, yaml, "2026-08-19").soldOut(), "전날도 멀집하다");
    }

    private Offer offerOf(String brands, String yaml, String day) {
        return serviceWith(List.of(), brands, on(day), yaml)
                .compare().stream()
                .filter(c -> c.brand().name().equals("굽네치킨"))
                .findFirst().orElseThrow()
                .offers().get(0);
    }

    // ── 수집이 읽은 소진은 같은 쿠폰의 선착순 배너에도 선다(2026-11-26 60계치킨) ──

    private static final String GOOBNE_BRANDS = """
            brands:
              굽네치킨:
                category: chicken
                aliases: [goobne]
            """;

    private static final String GOOBNE_BANNER = """
            banners:
              - id: goobne-8000
                brand: goobne
                platform: baemin
                url: https://example.test/a
                amount: {won: 8000}
                firstCome: issue
                startsAt: '2026-08-20T00:00:00'
                endsAt: '2026-08-20T23:59:59'
            """;

    private static OfferRecord ledgerFirstCome(int amount, boolean soldOut, String capturedAt) {
        return OfferRecord.builder("baemin", "굽네치킨")
                .amount(amount).offerType("discount").section("배짱할인 주말핫딜 선착순")
                .rawText(amount + "원").capturedAt(capturedAt).screenshotPath("x.jpg")
                .minOrderAmount(19000).soldOut(soldOut).build();
    }

    private Offer firstComeOffer(List<OfferRecord> ledger) {
        return serviceWith(ledger, GOOBNE_BRANDS, on("2026-08-20"), GOOBNE_BANNER)
                .compare().stream()
                .filter(c -> c.brand().name().equals("굽네치킨"))
                .findFirst().orElseThrow()
                .offers().get(0);
    }

    @Test
    void bannerInheritsTodaysSoldOutOfTheSameCouponFromTheLedger() {
        Offer offer = firstComeOffer(List.of(ledgerFirstCome(8000, true, "2026-08-20T10:00:00+09:00")));
        assertEquals(8000, offer.amount());
        assertTrue(offer.fromBanner(), "배너가 대표로 선다");
        assertTrue(offer.soldOut(), "원장이 오늘 소진을 읽었으면 배너도 소진이다");
    }

    @Test
    void yesterdaysLedgerSoldOutDoesNotReachTodaysBanner() {
        Offer offer = firstComeOffer(List.of(ledgerFirstCome(8000, true, "2026-08-19T20:00:00+09:00")));
        assertFalse(offer.soldOut(), "선착순은 매일 다시 풀린다");
    }

    @Test
    void aDifferentAmountIsADifferentCoupon() {
        Offer offer = firstComeOffer(List.of(ledgerFirstCome(7000, true, "2026-08-20T10:00:00+09:00")));
        assertFalse(offer.soldOut(), "금액이 다르면 관계없는 쿠폰이다");
    }

    @Test
    void aLaterOpenObservationBeatsAnEarlierSoldOut() {
        Offer offer = firstComeOffer(List.of(
                ledgerFirstCome(8000, true, "2026-08-20T10:00:00+09:00"),
                ledgerFirstCome(8000, false, "2026-08-20T11:30:00+09:00")));
        assertFalse(offer.soldOut(), "소진 뒤 다시 열렸으면 열림이다");
    }

    @Test
    void latestObservationIsJudgedByInstantNotByText() {
        // 서울 11:00(= 02:00Z)의 소진이 서울 10:30(= 01:30Z)의 열림보다 늦다. 글자로 견주면 "10:30"이 "02:00"보다 커서 틀린다.
        Offer offer = firstComeOffer(List.of(
                ledgerFirstCome(8000, false, "2026-08-20T10:30:00+09:00"),
                ledgerFirstCome(8000, true, "2026-08-20T02:00:00Z")));
        assertTrue(offer.soldOut());
    }

    @Test
    void todayIsTheSeoulDateEvenWhenTheOffsetIsZ() {
        // 2026-08-19T16:00Z = 서울 2026-08-20 01:00. 글자 앞머리는 08-19지만 오늘 관측이다.
        Offer offer = firstComeOffer(List.of(ledgerFirstCome(8000, true, "2026-08-19T16:00:00Z")));
        assertTrue(offer.soldOut());
    }

    @Test
    void anEarlierOpenObservationDoesNotKeepASoldOutCouponInTheRanking() {
        // 열림 10:00 뒤 소진 11:00: 열림 관측이 최고 할인에 남으면 카드는 소진인데 순위만 8,000원으로 선다.
        BrandComparison card = serviceWith(List.of(
                        ledgerFirstCome(8000, false, "2026-08-20T10:00:00+09:00"),
                        ledgerFirstCome(8000, true, "2026-08-20T11:00:00+09:00")),
                GOOBNE_BRANDS, on("2026-08-20"), GOOBNE_BANNER)
                .compare().stream()
                .filter(c -> c.brand().name().equals("굽네치킨"))
                .findFirst().orElseThrow();
        assertNull(card.maxConfirmedAmount(), "소진된 쿠폰은 순위 금액이 아니다");
        assertTrue(card.offers().get(0).soldOut());
    }

    @Test
    void dropsBannersThatCannotStandAsAnOffer() {
        // 정률·랜덤 배너는 이제 카드에도 선다(certainty가 EXACT가 아닐 뿐) - 그래서
        // "certainty == EXACT" 필터로는 이 테스트의 이름을 더는 못 지킨다. 진짜로 오퍼가
        // 하나도 못 서는 두 경우만 남긴다: 브랜드가 없는 배너(앱 전체 행사)와, 금액 칸
        // (amount:)이 없어 amountSpec을 못 만드는 배너. 문장 amount를 적은 옛 모양은
        // 2026-10-15부터 배너 자체가 dropped라 여기까지 오지 않는다(BannerCatalogTest가 박는다).
        String brands = """
                brands:
                  굽네치킨:
                    category: chicken
                    aliases: [goobne]
                  BBQ:
                    category: chicken
                """;
        String yaml = """
                banners:
                  - id: allapps-20260817
                    platform: baemin
                    url: https://example.test/b
                    amount: {won: 5000}
                    startsAt: '2026-08-17T00:00:00'
                    endsAt: '2026-08-23T23:59:59'
                  - id: noamount-20260817
                    brand: BBQ
                    platform: baemin
                    url: https://example.test/c
                    startsAt: '2026-08-17T00:00:00'
                    endsAt: '2026-08-23T23:59:59'
                  - id: goobne-20260817
                    brand: goobne
                    platform: yogiyo
                    url: https://example.test/a
                    amount: {won: 6500}
                    startsAt: '2026-08-17T00:00:00'
                    endsAt: '2026-08-23T23:59:59'
                """;
        List<String> names = serviceWith(List.of(), brands, on("2026-08-20"), yaml)
                .compare().stream().map(c -> c.brand().name()).toList();

        // 브랜드 없는 배너(붙을 카드가 없다)와 금액 칸 없는 배너(BBQ, 붙을 값이 없다)는 안 선다.
        assertEquals(List.of("굽네치킨"), names);
    }

    @Test
    void dropsBannersOnceTheirPeriodHasPassed() {
        // 기간이 지나면 알아서 빠져야 한다 — 손으로 지우게 하면 지난 행사가
        // 계속 카드에 남는다.
        String brands = """
                brands:
                  굽네치킨:
                    category: chicken
                    aliases: [goobne]
                """;
        assertEquals(List.of(),
                serviceWith(List.of(), brands, on("2026-08-24"), BANNER_YAML).compare());
    }

    @Test
    void countsEventAndBestCombinationOffersTowardTheBestDiscount() {
        // 상한("최대")만 정렬에서 뺀다 — 최소주문금액을 채워야 나오는 값이라 얼마를
        // 받는지가 아직 안 정해졌다. 확정(EXACT) 배너 오퍼는 액수 자체가 확정이라 그대로 든다.
        String brands = """
                brands:
                  굽네치킨:
                    category: chicken
                    aliases: [goobne]
                """;
        BrandComparison card = serviceWith(List.of(), brands, on("2026-08-20"), BANNER_YAML)
                .compare().stream()
                .filter(c -> c.brand().name().equals("굽네치킨"))
                .findFirst().orElseThrow();

        assertEquals(6500, card.maxConfirmedAmount());
    }

    // ── 오픈 전 배민 선착순 링크 필터가 다른 오퍼를 건드리지 않는다(2026-10-24 사용자) ──

    private static OfferRecord ledger(String platform, String brand, String section, String conditions, String link,
                                      int amount) {
        return OfferRecord.builder(platform, brand)
                .amount(amount)
                .offerType("discount")
                .section(section)
                .conditions(conditions)
                .link(link)
                .rawText(amount + "원")
                .capturedAt("2026-10-24T08:00:00+09:00")
                .screenshotPath("path.jpg")
                .minOrderAmount(19000)
                .soldOut(false)
                .build();
    }

    /** "브랜드/앱" 또는 "브랜드/앱#first-come" -> 그 오퍼의 링크. 브랜드마다 앱 하나씩만 둔다(같은 앱의 선착순과 상시는 한 칸으로 합쳐진다). */
    private java.util.Map<String, String> linksOf(Clock clock) {
        String brands = """
                brands:
                  노랑통닭:
                    category: chicken
                  교촌치킨:
                    category: chicken
                  굽네치킨:
                    category: chicken
                  BBQ:
                    category: chicken
                  맘스터치:
                    category: burger
                """;
        List<OfferRecord> records = List.of(
                ledger("baemin", "노랑통닭", "배짱할인 주말핫딜 선착순", "오전 10시 오픈 선착순", null, 6000),
                ledger("baemin", "교촌치킨", "쿠폰함 보유쿠폰", null, null, 3000),
                ledger("baemin", "굽네치킨", "배짱할인 주말핫딜 선착순", "오전 10시 오픈 선착순", "https://own.test/gubne", 2000),
                ledger("yogiyo", "BBQ", "배짱할인 주말핫딜 선착순", "오전 10시 오픈 선착순", "https://example.test/yogiyo", 5000),
                ledger("coupangeats", "맘스터치", "위클리 슈퍼딜 > 브랜드 할인", null, "https://share.coupangeats.com/test", 4000));
        java.util.Map<String, String> links = new java.util.LinkedHashMap<>();
        for (BrandComparison c : serviceWith(records, brands, clock).compare()) {
            for (Offer o : c.offers()) {
                links.put(c.brand().name() + "/" + o.platform() + (o.firstCome() ? "#first-come" : ""), o.link());
                sources.put(c.brand().name() + "/" + o.platform() + (o.firstCome() ? "#first-come" : ""), o.linkSource());
                assertLinkPaired(o);
            }
        }
        return links;
    }

    /** linksOf가 마지막으로 돌린 결과의 출처. 키는 linksOf와 같다. */
    private final java.util.Map<String, LinkSource> sources = new java.util.LinkedHashMap<>();

    /** link와 linkSource는 짝이다. link가 없을 때만 NONE. */
    private static void assertLinkPaired(Offer o) {
        assertEquals(o.link() == null, o.linkSource() == LinkSource.NONE, o.toString());
    }

    @Test
    void beforeOpeningOnlyTheBaeminFirstComeOfferGetsTheBaejjangHubLink() {
        Clock nineAm = Clock.fixed(Instant.parse("2026-10-24T00:00:00Z"), SEOUL); // KST 09:00
        var links = linksOf(nineAm);

        assertEquals(com.discounttracker.offer.FirstComeLinkFilter.BAEMIN_BAEJJANG_HUB_LINK,
                links.get("노랑통닭/baemin#first-come"));
        assertNull(links.get("교촌치킨/baemin"));                                    // 상시 배민 오퍼
        assertEquals("https://own.test/gubne", links.get("굽네치킨/baemin#first-come")); // 자기 링크가 있는 선착순
        assertEquals("https://example.test/yogiyo", links.get("BBQ/yogiyo#first-come")); // 다른 앱의 선착순
        assertEquals("https://share.coupangeats.com/test", links.get("맘스터치/coupangeats"));
        assertEquals(5, links.size());

        assertEquals(LinkSource.ADDED, sources.get("노랑통닭/baemin#first-come"));
        assertEquals(LinkSource.NONE, sources.get("교촌치킨/baemin"));
        assertEquals(LinkSource.RECORD, sources.get("굽네치킨/baemin#first-come"), "자기 링크가 있으면 필터가 덮지 않는다");
        assertEquals(LinkSource.RECORD, sources.get("BBQ/yogiyo#first-come"));
        assertEquals(LinkSource.RECORD, sources.get("맘스터치/coupangeats"));
    }

    @Test
    void afterOpeningEveryOfferKeepsItsOwnLink() {
        Clock tenThirty = Clock.fixed(Instant.parse("2026-10-24T01:30:00Z"), SEOUL); // KST 10:30
        var links = linksOf(tenThirty);

        assertNull(links.get("노랑통닭/baemin#first-come"));
        assertEquals(LinkSource.NONE, sources.get("노랑통닭/baemin#first-come"), "오픈 뒤에는 추가된 링크가 없다");
        assertNull(links.get("교촌치킨/baemin"));
        assertEquals("https://own.test/gubne", links.get("굽네치킨/baemin#first-come"));
        assertEquals("https://example.test/yogiyo", links.get("BBQ/yogiyo#first-come"));
        assertEquals("https://share.coupangeats.com/test", links.get("맘스터치/coupangeats"));
    }

    @Test
    void theFilterUsesTheConditionOfTheMergedFirstComeOffer() {
        // 같은 칸의 새 기록에 오픈 시각 글자가 없고 옛 기록에만 있어도, 합친 오퍼의 조건으로 판정한다.
        String brands = """
                brands:
                  노랑통닭:
                    category: chicken
                """;
        List<OfferRecord> records = List.of(
                ledger("baemin", "노랑통닭", "배짱할인 주말핫딜 선착순", "오전 10시 오픈 선착순", null, 6000),
                ledger("baemin", "노랑통닭", "배짱할인 주말핫딜 선착순", null, null, 6000));
        Clock nineAm = Clock.fixed(Instant.parse("2026-10-24T00:00:00Z"), SEOUL);
        Offer o = serviceWith(records, brands, nineAm).compare().get(0).offers().get(0);

        assertTrue(o.firstCome());
        assertEquals(com.discounttracker.offer.FirstComeLinkFilter.BAEMIN_BAEJJANG_HUB_LINK, o.link());
        assertEquals(LinkSource.ADDED, o.linkSource());
    }

    private static OfferRecord soldOutLedger(String section, String conditions, boolean soldOut) {
        return OfferRecord.builder("baemin", "노랑통닭")
                .amount(6000)
                .offerType("discount")
                .section(section)
                .conditions(conditions)
                .rawText("6000원")
                .capturedAt("2026-10-24T08:00:00+09:00")
                .screenshotPath("path.jpg")
                .minOrderAmount(19000)
                .soldOut(soldOut)
                .build();
    }

    private static final String SOLD_OUT_BRANDS = """
            brands:
              노랑통닭:
                category: chicken
            """;

    @Test
    void soldOutBaeminFirstComeGoesToTheHubAfterOpeningToo() {
        List<OfferRecord> records = List.of(
                soldOutLedger("배짱할인 주말핫딜 선착순", "오전 10시 오픈 선착순", true));
        Clock tenThirty = Clock.fixed(Instant.parse("2026-10-24T01:30:00Z"), SEOUL); // KST 10:30
        Offer o = serviceWith(records, SOLD_OUT_BRANDS, tenThirty).compare().get(0).offers().get(0);

        assertTrue(o.firstCome());
        assertEquals(com.discounttracker.offer.FirstComeLinkFilter.BAEMIN_BAEJJANG_HUB_LINK, o.link());
        assertEquals(LinkSource.ADDED, o.linkSource());
    }

    @Test
    void soldOutFirstComeBehindALiveRegularOfferLeavesTheLinkAlone() {
        List<OfferRecord> records = List.of(
                soldOutLedger("배짱할인 주말핫딜 선착순", "오전 10시 오픈 선착순", true),
                soldOutLedger("쿠폰함 보유쿠폰", null, false));
        Clock tenThirty = Clock.fixed(Instant.parse("2026-10-24T01:30:00Z"), SEOUL);
        Offer o = serviceWith(records, SOLD_OUT_BRANDS, tenThirty).compare().get(0).offers().get(0);

        assertFalse(o.firstCome());
        assertNull(o.link());
        assertEquals(LinkSource.NONE, o.linkSource());
    }

    @Test
    void firstComeBeforeOpeningDoesNotReplaceTheStandingOffer() {
        // 2026-12-06 요기요: "오후 3시 오픈" 선착순이 상시보다 커 상시 자리를 차지했고 오픈 전 웹이 숨겨 상시까지 사라졌다.
        String brands = """
                brands:
                  BBQ:
                    category: chicken
                """;
        List<OfferRecord> records = List.of(
                ledger("yogiyo", "BBQ", "배짱할인 선착순", "오후 3시 오픈 선착순", "https://example.test/yogiyo", 8000),
                ledger("yogiyo", "BBQ", "쿠폰함 보유쿠폰", null, "https://example.test/yogiyo", 3000));

        List<Offer> before = serviceWith(records, brands, Clock.fixed(Instant.parse("2026-10-24T05:00:00Z"), SEOUL)) // KST 14:00
                .compare().get(0).offers();
        assertEquals(2, before.size(), "오픈 전에는 상시와 선착순이 따로 내려간다");
        assertTrue(before.stream().anyMatch(o -> !o.firstCome() && o.amount() == 3000), "상시가 남는다");
        assertTrue(before.stream().anyMatch(o -> o.firstCome() && o.amount() == 8000));

        List<Offer> after = serviceWith(records, brands, Clock.fixed(Instant.parse("2026-10-24T06:30:00Z"), SEOUL)) // KST 15:30
                .compare().get(0).offers();
        assertEquals(1, after.size(), "오픈 뒤에는 예전처럼 한 칸으로 합친다");
        assertTrue(after.get(0).firstCome());
        assertEquals(8000, after.get(0).amount());
    }

    @Test
    void newerSoldOutFirstComeHidesOlderRandomOfTheSameAmount() {
        // 2026-12-09 이삭토스트 쿠팡이츠: 어제 랜덤 7,000원이 오늘 소진된 선착순 7,000원을 가리고 살아 있는 7,000원으로 떴다.
        String brands = """
                brands:
                  이삭토스트:
                    category: snack
                """;
        List<OfferRecord> records = List.of(
                OfferRecord.builder("coupangeats", "이삭토스트").amount(3000).offerType("discount")
                        .section("쿠폰함 보유쿠폰").rawText("3,000원").capturedAt("2026-12-08T08:46:58+09:00")
                        .screenshotPath("x.png").minOrderAmount(15000).build(),
                OfferRecord.builder("coupangeats", "이삭토스트").amount(7000).qualifier("랜덤").offerType("discount")
                        .section("위클리 슈퍼딜 > 이벤트 쿠폰").rawText("최대 7,000원 할인(랜덤)")
                        .capturedAt("2026-12-08T18:57:42+09:00").screenshotPath("x.png").build(),
                OfferRecord.builder("coupangeats", "이삭토스트").amount(7000).offerType("discount")
                        .section("위클리 슈퍼딜 > 선착순 특가").rawText("7,000원할인 · 선착순")
                        .capturedAt("2026-12-09T16:12:26+09:00").screenshotPath("x.png").soldOut(true).build());

        List<Offer> offers = serviceWith(records, brands, Clock.fixed(Instant.parse("2026-12-09T08:00:00Z"), SEOUL))
                .compare().get(0).offers();

        assertEquals(1, offers.size(), "어제 랜덤 7,000원은 오늘 선착순 관측에 진다");
        Offer o = offers.get(0);
        assertEquals(3000, o.amount(), "소진된 선착순 대신 상시가 대표다(ADR-033)");
        assertTrue(o.tiers().stream().anyMatch(t -> t.amount() == 7000 && Boolean.TRUE.equals(t.soldOut())));
    }
}
