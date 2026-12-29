package com.discounttracker.offer;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.LocalDate;
import java.util.List;

/**
 * 브랜드 하나에 대한 앱 하나의 할인. 화면에 칩 하나로 그려지는 단위다.
 *
 * <p>{@code status}는 안에서만 enum이고 JSON으로는 프론트가 쓰던
 * {@code "confirmed"}/{@code "held"} 소문자로 나간다.
 *
 * <p>칩을 펼치면 나오는 상세(최소주문금액·구간 할인·조건)는 원장에서 그대로
 * 흘려보낸다. 아직 안 채워진 값은 {@code null}로 내려가고, "미확인"이라고
 * 쓰는 건 화면 몫이다.
 */
public record Offer(String platform, Integer amount, String qualifier,
                    @JsonIgnore OfferStatus status,
                    String rawText, @JsonIgnore String screenshotPath, String capturedAt,
                    Integer minOrderAmount, String tierMode, List<DiscountTier> tiers, String conditions,
                    String expiresAt, String badge, boolean soldOut,
                    // 이 오퍼만 가리키는 곳. 배너에서 세운 오퍼가 그 행사
                    // 딥링크를 들고 온다. null이면 프론트가 브랜드 링크로
                    // 떨어진다 — 브랜드 링크를 대체하지는 않는다.
                    String link,
                    @JsonIgnore Membership membership,
                    // 배너에서 세운 오퍼인가. 출처 축이다 - qualifier의 "행사"가 같은 사실의
                    // 중복이었다. 웹이 읽어야 해서 이행 기간에 응답에 싣는다.
                    boolean fromBanner,
                    // 선착순 배너에서 세운 오퍼인가. 상시 원장 오퍼와 다른 쿠폰이라 따로 된 칸에
                    // 선다(2026-09-30). 웹이 오퍼 키를 서버 칸과 같게 만들려고 읽는다. 선착순을 구간으로
                    // 붙인 상시 오퍼는 선착순이 대표 금액을 낼 때 true다(푸시 제목 "선착순", 클릭 기록).
                    boolean firstCome,
                    // 이 금액을 액면대로 견줄 수 있나. 원장 qualifier에서 끌어낸다.
                    Certainty certainty,
                    // 무엇을 주는가. 원장에서 온 오퍼는 전부 discount다.
                    AmountKind kind,
                    // 이 오퍼를 처음 본 시각(OfferRecord.firstSeenAt 그대로). 웹이 방문자 기준으로 New를 판정한다.
                    String firstSeenAt,
                    // 이력이 판정한 신규 여부(설계 2026-10-09). null = 모름.
                    @JsonProperty("isNew") Boolean isNew,
                    // 원장의 구조화 조건(OfferRecord.qualifiers 그대로, #155). null = 모름, [] = 조건 없음.
                    List<String> qualifiers,
                    // link가 어디서 왔나(#203). link와 항상 짝이다: link가 null이면 NONE.
                    LinkSource linkSource,
                    // 날짜만 아는 관측일(yyyy-MM-dd). capturedAt이 없을 때만 있다(#285). 배너 오퍼가 오늘 날짜를 싣는다.
                    String capturedOn,
                    // 배너의 via(예: naverpay)와 spec.channel(배달, 포장). 원장 오퍼는 null. 표시와 거르기 전용이다.
                    String via, String channel) {

    /**
     * 구간과 조건 목록은 원장 레코드의 목록을 그대로 들고 있지 않고 못 고치는 사본으로 둔다(#583).
     * 비교 결과를 요청 사이에 들고 있어서, 부르는 쪽이 고치면 다음 요청이 오염된다. null(모름)은 그대로 둔다.
     */
    public Offer {
        tiers = tiers == null ? null : java.util.Collections.unmodifiableList(new java.util.ArrayList<>(tiers));
        qualifiers = qualifiers == null ? null
                : java.util.Collections.unmodifiableList(new java.util.ArrayList<>(qualifiers));
    }

    /** 배너에서 세운 오퍼의 offerType. BrandComparisonService가 적는 값과 같다. */
    public static final String BANNER_OFFER_TYPE = "banner";
    /** 선착순 배너에서 세운 오퍼의 offerType. 배너이기도 하다. */
    public static final String BANNER_FIRST_COME_OFFER_TYPE = "banner-first-come";
    /** 원장 구역 이름에 이 말이 있으면 선착순 관측이다. 수집기 store.FIRST_COME_MARK와 같은 값. */
    public static final String FIRST_COME_SECTION_MARK = "선착순";
    /** 쿠폰을 포개 쓴다는 뜻. OfferRecord.isCumulative와 같은 값이다. */
    private static final String CUMULATIVE_TIER_MODE = "cumulative";

    /**
     * 원장 한 줄을 오늘 기준으로 화면에 내보낼 모습으로 바꾼다.
     *
     * <p>종료일이 지난 구간은 빼고, 대표 금액도 남은 구간에 맞춰 내린다
     * ({@link OfferRecord#liveTiers}·{@link OfferRecord#amountAsOf}). 나머지
     * 값은 원장 그대로다.
     */
    public static Offer from(OfferRecord r, LocalDate today) {
        // fromBanner와 linkSource가 같은 판정을 쓰도록 한 번만 계산한다.
        boolean fromBanner = BANNER_OFFER_TYPE.equals(r.offerType())
                || BANNER_FIRST_COME_OFFER_TYPE.equals(r.offerType());
        return new Offer(r.platform(), r.amountAsOf(today), r.qualifier(),
                r.status(), r.rawText(), r.screenshotPath(), r.capturedAt(),
                r.minOrderAmount(), r.tierMode(), r.liveTiers(today), r.conditions(), r.expiresAt(), r.badge(),
                Boolean.TRUE.equals(r.soldOut()), r.link(), r.membershipTier(),
                fromBanner,
                // 원장의 선착순 관측(배짱할인 주말핫딜 선착순 등)도 선착순 칸에 선다. 소진 감시봇이 생기기 전까지는
                // 상시와 별개 오퍼다(2026-10-01 사용자). 같은 앱에서 무엇을 보일지는 mergeSameFirstCome가 고른다.
                BANNER_FIRST_COME_OFFER_TYPE.equals(r.offerType())
                        || (r.section() != null && r.section().contains(FIRST_COME_SECTION_MARK)),
                Certainty.fromQualifier(r.qualifier()), AmountKind.from(r.kind()), r.firstSeenAt(), null,
                r.qualifiers(),
                r.link() == null ? LinkSource.NONE : (fromBanner ? LinkSource.BANNER : LinkSource.RECORD),
                r.capturedOn(), r.via(), r.channel());
    }

    @JsonProperty("status")
    public String statusKey() {
        return status.key();
    }

    @JsonProperty("membership")
    public String membershipKey() {
        return membership.key();
    }

    int amountOrZero() {
        return amount == null ? 0 : amount;
    }

    /**
     * 같은 (브랜드, 앱)에 오퍼가 둘 이상 잡혔을 때 남길 쪽.
     *
     * <p>확정을 우선하고, 같은 등급이면 더 최근에 캡처한 쪽 — 재확인해서
     * 다시 잡은 값이 더 정확하다고 본다(원장 쪽 store.py._prefer와 같은
     * 규칙). 캡처 시각까지 같으면(주로 테스트처럼 인위적으로 같은 값을
     * 넣은 경우) 그제서야 금액이 큰 쪽으로 가른다.
     *
     * <p>bhc 실측(2026-07-31)에서 확인된 문제: alias(대소문자 "bhc"/
     * "BHC")로 묶인 두 레코드 중 옛날 리스트 캡처("BHC", 3,500원,
     * 2026-07-27)가 방금 상세를 확인한 새 레코드("bhc", 3,000원,
     * 2026-07-31)보다 금액이 커서, 금액 기준으로는 옛날 값이 이겨
     * 새로 확인한 최소주문금액이 통째로 묻혔다. 별칭을 잘못 묶어 서로
     * 다른 가게가 한 브랜드로 합쳐지는 사고도 여전히 있을 수 있지만,
     * 조용히 아무거나 버리는 것보다 규칙을 정해두는 편이 낫다.
     *
     * <p>다만 진 쪽의 상세(최소주문금액·구간·조건)까지 통째로 버리지는
     * 않는다 — 예를 들어 예전에 확정으로 잡힌 "5,000원"에 최소주문금액이
     * 없고, 나중에 재확인하며 조건만 캡처한 needs_review 레코드가 있다면
     * 그 조건은 살려서 확정값에 붙인다. 이 병합이 없으면 검수용으로 남겨둔
     * 기록이 API 응답에서 통째로 사라져, 그 정보를 모은 수고가 없던 일이
     * 된다.
     *
     * <p>단, 이긴 쪽과 진 쪽 둘 다 금액을 알고 그 값이 다르면 병합하지
     * 않는다 — 훌랄라참숯바베큐치킨 실측(2026-07-31)에서 확인된 문제:
     * 땡겨요의 확정 5,000원 오퍼(전체 메뉴)에 다른 needs_review
     * 12,100원 오퍼(순살 참숯구이 한정 쿠폰)의 조건 문구가 그대로
     * 붙어, 5,000원 오퍼가 마치 그 메뉴로 한정된 것처럼 보였다. 금액이
     * 다르면 같은 쿠폰의 재확인이 아니라 서로 다른 쿠폰일 가능성이 커서,
     * 상세를 섞어 붙이는 것보다 비워두는 편이 정직하다.
     *
     * <p>반대로 진 쪽 금액을 아예 모르면(예: 쿠폰 조건 문장이 복잡해
     * 자동 매칭에 실패해 금액을 비워 두고 조건만 원문으로 남긴 기록)
     * "금액이 다르다"고 단정할 근거가 없으므로 병합을 막지 않는다 —
     * 꾸브라꼬숯불치킨 실측(2026-07-31)에서 이 경우까지 막았더니 상세를
     * 확인하려 시도했다는 사실 자체가 사라졌다.
     */
    public Offer preferredOver(Offer other) {
        boolean thisWins;
        if (status.isConfirmed() != other.status.isConfirmed()) {
            thisWins = status.isConfirmed();
        } else if (fromBanner != other.fromBanner) {
            // 배너(그날 확인한 행사)가 원장을 이긴다. 예전에는 배너 capturedAt이 늘 오늘 23:59:59라 암묵적으로
            // 그랬다. 값이 없어지면서 규칙을 여기 적는다. 빠지면 2026-09-03 사고(오늘 등록한 배너가 어제 원장에 져서
            // 카드에 안 뜸)가 되살아난다.
            thisWins = fromBanner;
        } else if (capturedAt == null || other.capturedAt == null || capturedAt.equals(other.capturedAt)) {
            thisWins = amountOrZero() >= other.amountOrZero();
        } else {
            thisWins = capturedAt.compareTo(other.capturedAt) >= 0;
        }
        Offer winner = thisWins ? this : other;
        Offer loser = thisWins ? other : this;
        // 배너가 이겨도 원장 금액이 더 크면 원장이 대표가 되고 배너는 한 구간으로 붙는다(#436). 배너가 대표면 카드
        // 대표 금액이 구간 최대보다 낮게 섰다(2026-11-20 요기요 bhc: 배너 3,000원, 원장 6,000원). 배너는 구간으로
        // 카드에 남으므로 2026-09-03 사고(배너가 카드에 안 뜸)는 되살아나지 않는다. 겹쳐 쓰는 사다리는 섞지 않는다.
        if (winner.fromBanner && !loser.fromBanner && winner.amount != null && loser.amount != null
                && loser.amount > winner.amount && !CUMULATIVE_TIER_MODE.equals(loser.tierMode)
                // 원장이 대표가 되면 상태, 품절, 멤버십도 원장 것이다. 이 셋이 배너와 다르면 배너 표시가 틀어지므로
                // 예전 규칙(배너 대표)대로 둔다(PR #441 리뷰).
                && winner.status.isConfirmed() == loser.status.isConfirmed() && !loser.soldOut
                && winner.soldOut == loser.soldOut && (winner.membership == loser.membership || winner.membership == Membership.UNKNOWN)) {
            return loser.tiers == null ? loser.convergedWith(winner) : loser.withBannerRung(winner);
        }
        return winner.withDetailFrom(loser).convergedWith(loser);
    }

    /** 원장 택일 사다리에 배너 쿠폰을 한 구간으로 붙인다. 같은 쿠폰인 구간이 이미 있으면 그대로 둔다(#434). */
    private Offer withBannerRung(Offer banner) {
        if (tiers.stream().anyMatch(t -> sameCouponRung(t, banner.amount, banner.minOrderAmount)
                && !Boolean.TRUE.equals(t.soldOut()))) return this;
        List<DiscountTier> ladder = new java.util.ArrayList<>(tiers);
        ladder.add(new DiscountTier(banner.minOrderAmount, banner.amount, null, null, null, null, null));
        return new Offer(platform, amount, qualifier, status, rawText, screenshotPath, capturedAt,
                minOrderAmount, "exclusive", List.copyOf(ladder), conditions, expiresAt, badge,
                soldOut, link, membership, fromBanner, firstCome, certainty, kind, firstSeenAt, isNew, qualifiers, linkSource, capturedOn, via, channel);
    }

    private static boolean sameCouponRung(DiscountTier t, Integer amount, Integer minOrder) {
        return java.util.Objects.equals(t.amount(), amount)
                && (t.minOrder() == null || java.util.Objects.equals(t.minOrder(), minOrder))
                && t.channel() == null && t.note() == null && t.membership() == null;
    }

    /**
     * 진 쪽에서 끌어올 수 있는 값. <b>화면 어디에 찍히는 값인지</b>로 가른다.
     *
     * <p>상세를 열어야 보이는 값(최소주문금액, 구간, 조건)은 목록 캡처에
     * 없는 것이 정상이라 끌어온다. 반면 {@code badge}는 목록 카드에 금액과
     * 나란히 찍힌다 — 최신 캡처가 그 카드를 보고도 안 적었으면 "못 봤다"가
     * 아니라 "없어졌다"이다. 그래서 병합하지 않는다.
     *
     * <p>2026-08-22 실측: 청년피자 땡겨요의 근거 없는 backfill 배지가
     * 08-17 자동 전수 캡처를 이기고 되살아났다.
     *
     * <p>{@code expiresAt}도 목록에 찍히는 값이라 같은 이유로 병합하지
     * 않는다. 2026-09-04 실측: 쿠팡이츠 명랑핫도그·뚜레쥬르가 그날 허브에
     * 걸려 있는데도 사라졌다 — 전날 쿠폰함에서 읽은 발급 쿠폰의 "오늘까지"가
     * 같은 브랜드의 허브 타일로 옮겨붙어, 오늘 본 오퍼가 어제 만료된 것으로
     * 판정됐다. 쿠폰은 당일 만료돼도 프로모션은 계속 돈다.
     *
     * <p>tracker의 {@code store.MERGEABLE_DETAIL}과 <b>글자까지 같아야
     * 한다</b>(ADR-016).
     */
    private Offer withDetailFrom(Offer other) {
        boolean sameCoupon = amount == null || other.amount == null || amount.equals(other.amount);
        Integer mergedMinOrder = minOrderAmount != null ? minOrderAmount
                : sameCoupon ? other.minOrderAmount : null;
        List<DiscountTier> mergedTiers = tiers != null ? tiers
                : sameCoupon ? other.tiers : null;
        String mergedConditions = conditions != null ? conditions
                : sameCoupon ? other.conditions : null;
        // membership은 화면에 따라 찍힌다 — 쿠폰함엔 있고 허브 카드엔 없다.
        // 허브가 이기면 UNKNOWN이라 쿠폰함 관측을 채운다. NONE은 관측이라
        // 안 덮인다. tracker store.MERGEABLE_DETAIL과 같다(ADR-016).
        Membership mergedMembership = membership != Membership.UNKNOWN ? membership
                : sameCoupon && other.membership != null ? other.membership : membership;
        // badge는 원칙적으로 안 옮긴다(목록 카드에 찍히는 값). 예외 하나: 이긴 쪽이
        // membership을 모른 채(UNKNOWN) 찍혔으면 badge도 못 본 것이다 — 쿠팡이츠 허브
        // 카드엔 와우 표시가 없고 둘 다 쿠폰함에서 온다(2026-09-18 던킨). tracker
        // store._prefer와 같다(ADR-016).
        String mergedBadge = badge != null ? badge
                : sameCoupon && membership == Membership.UNKNOWN && other.membership != null
                        && other.membership != Membership.UNKNOWN ? other.badge : badge;
        // 구조화 조건은 conditions와 같다. []도 관측이라 안 덮인다(#155).
        List<String> mergedQualifiers = qualifiers != null ? qualifiers
                : sameCoupon ? other.qualifiers : null;
        if (mergedMinOrder == minOrderAmount && mergedTiers == tiers && mergedConditions == conditions
                && mergedMembership == membership && mergedBadge == badge && mergedQualifiers == qualifiers) {
            return this;
        }
        // soldOut은 병합하지 않는다 — 이긴 쪽 자신의 amount에 매인 상태라
        // 진 쪽에서 옮겨 붙이면 관계없는 확정 레코드가 잘못 품절로 보인다.
        //
        // link도 병합하지 않는다. 진 쪽 링크는 그쪽 금액으로 가는 길이라,
        // 이긴 금액에 붙이면 화면에 적힌 값과 눌러서 가는 곳이 어긋난다.
        //
        return new Offer(platform, amount, qualifier, status, rawText, screenshotPath, capturedAt,
                mergedMinOrder, tierMode, mergedTiers, mergedConditions, expiresAt, mergedBadge, soldOut,
                link, mergedMembership, fromBanner, firstCome, certainty, kind, earlier(firstSeenAt, other.firstSeenAt), isNew,
                mergedQualifiers, linkSource, capturedOn, via, channel);
    }

    /**
     * 배너 오퍼와 원장 오퍼가 같은 (브랜드, 앱)에 겹쳤을 때 <b>둘 다 남긴다</b>.
     *
     * <p>배너는 그날 확인한 행사고 원장은 상시 쿠폰이다. 한 브랜드에 둘이
     * 동시에 있을 수 있는데, 지금까지는 {@link #preferredOver}가 승자만
     * 남기고 진 쪽을 통째로 버렸다 — {@link #withDetailFrom}의 상세 병합은
     * <b>금액이 같을 때만</b> 돈다.
     *
     * <p>2026-09-12 실측: 빽다방 배민 카드에 배짱할인 핫딜 7,000원만 남고,
     * 원장의 상시 브랜드쿠폰 3,000원(15,000원↑)이 사라졌다. 둘 다 실제로
     * 받을 수 있는 쿠폰인데 화면에는 하나만 있었다.
     *
     * <p>택일({@code exclusive})로 합친다 — 한 주문에 쿠폰 한 장이라
     * 겹쳐 쓰는 값이 아니다. 대표 금액은 이긴 쪽 그대로다.
     *
     * <p>원장끼리 겹친 경우는 건드리지 않는다. 그건 같은 쿠폰을 두 번 잡은
     * 중복이거나 정정이라, 사다리로 붙이면 없던 선택지를 지어내게 된다
     * (ADR-016).
     */
    private Offer convergedWith(Offer loser) {
        if (fromBanner == loser.fromBanner) return this;      // 둘 다 배너거나 둘 다 원장
        if (amount == null || loser.amount == null) return this;
        if (amount.equals(loser.amount)) return this;         // 같은 쿠폰이다
        if (tiers != null) return this;                       // 이긴 쪽이 이미 사다리다

        // 진 쪽이 **겹쳐 쓰는** 사다리면 섞지 않는다. cumulative는 쿠폰을
        // 포개 쓴다는 뜻이라, 택일인 배너 쿠폰을 그 사다리에 끼워 넣으면
        // 받을 수 없는 조합을 만든다(ADR-019).
        if (CUMULATIVE_TIER_MODE.equals(loser.tierMode)) return this;

        // **배너 conditions를 구간 note로 내리지 않는다.** 한때 그렇게 했다가
        // 되돌렸다(2026-09-12). Banner.displayConditions()는 "extra에서
        // 최소주문 언급만 뺀 값"이라, 단일 브랜드 핫딜에서는 조건이 맞지만
        // 여러 브랜드를 나열한 배너에서는 **브랜드 목록**이다. 라이브에
        // 이런 것들이 나갔다:
        //
        //     푸라닭 5,000원   note="푸라닭·던킨"
        //     반올림피자 6,000 note="12시-반올림피자/17시-BBQ, 자담치킨"
        //     빽다방 1,900원   note="(배달 한정)/(픽업 한정)"   <- 떼고 남은 찌꺼기
        //
        // 구간별 조건은 산문이 아니라 구조화된 값에서 와야 한다 — 쿠폰함이
        // 쿠폰마다 badge를 주므로 그쪽에서 채운다(build_couponbox_records).
        List<DiscountTier> ladder = new java.util.ArrayList<>();
        ladder.add(new DiscountTier(minOrderAmount, amount, null, null, null, null, null));
        if (loser.tiers != null) {
            // 진 쪽이 이미 택일 사다리면 그 단을 다 살린다. 하나만 남기면
            // 원래 문제(진 쪽이 사라진다)가 그대로다.
            // 단, 이긴 쪽 구간과 같은 쿠폰(금액이 같고 최소주문이 같거나 모르고 채널·조건 문장이 없다)은 한 번만
            // 남긴다. 배너 3,000원(18,000원↑)과 원장 사다리의 3,000원(18,000원↑)이 두 구간으로 나갔다(2026-11-20 요기요 bhc).
            loser.tiers.stream()
                    .filter(t -> !sameCouponRung(t, amount, minOrderAmount))
                    .forEach(ladder::add);
        } else {
            ladder.add(new DiscountTier(loser.minOrderAmount, loser.amount,
                    null, null, null, null, null));
        }
        return new Offer(platform, amount, qualifier, status, rawText, screenshotPath, capturedAt,
                minOrderAmount, "exclusive", List.copyOf(ladder), conditions, expiresAt, badge,
                soldOut, link, membership, fromBanner, firstCome, certainty, kind, firstSeenAt, isNew, qualifiers, linkSource, capturedOn, via, channel);
    }

    /**
     * 같은 앱의 선착순 오퍼를 이 상시 오퍼의 한 구간으로 붙인다(2026-10-15 사용자: 선착순을 상시의
     * 구간으로 합친다, tracker REFACTOR-BACKLOG 15). 전에는 금액 큰 쪽 하나만 서서, 소진을 못 본
     * 사이에는 끝난 선착순이 상시를 가렸고 선착순이 서면 상시가 카드에서 사라졌다.
     *
     * <p>선착순 구간에는 소진 여부와 선착순 오퍼의 조건 문구("오전 10시 오픈 선착순")를 그대로 단다.
     * 오퍼 전체의 조건은 상시 것이다 - 선착순 조건을 오퍼에 두면 모든 구간에 걸린 것처럼 읽힌다
     * ({@link DiscountTier} note). 대표 금액과 그 금액의 최소주문, 배지, 링크는 받을 수 있는 큰 쪽이
     * 낸다(한쪽이 품절이면 다른 쪽). 오퍼는 두 쪽 다 품절일 때만 품절이다. 멤버십은 받을 수 있는 구간
     * 중 덜 제한적인 값이다(ADR-029). 붙일 수 없으면(선착순이 이미 사다리, 상시가 겹쳐 쓰는 사다리, 금액 모름) null.
     */
    public Offer withFirstComeTier(Offer first) {
        if (first.tiers != null || amount == null || first.amount == null) return null;
        if (CUMULATIVE_TIER_MODE.equals(tierMode)) return null;   // 택일 쿠폰을 겹쳐 쓰는 사다리에 못 끼운다
        List<DiscountTier> ladder = new java.util.ArrayList<>();
        String until = java.util.Objects.equals(first.expiresAt, expiresAt) ? null : first.expiresAt;
        // 멤버십은 구간마다 단다. 웹은 구간에 멤버십이 없으면 오퍼 것을 물려 그린다 - 상시가 배민클럽
        // 전용이면 선착순 구간까지 배민클럽으로 읽혔다(2026-10-15 두찜 배민 비교). 오퍼 값은 덜 제한적인
        // 쪽이다(ADR-029, Membership#restriction).
        ladder.add(new DiscountTier(first.minOrderAmount, first.amount, null, null, null,
                first.soldOut ? Boolean.TRUE : null, until, first.firstComeNote(), tierKey(first.membership),
                // 붙이는 구간은 선착순 오퍼에서 왔다. 문장(note)과 별개로 구조값에도 싣는다.
                List.of("선착순")));
        String own = tierKey(membership);
        if (tiers != null) {
            for (DiscountTier t : tiers) {
                ladder.add(t.membership() != null || own == null ? t : new DiscountTier(t.minOrder(), t.amount(),
                        t.percent(), t.cap(), t.channel(), t.soldOut(), t.expiresAt(), t.note(), own, t.qualifiers()));
            }
        } else {
            ladder.add(new DiscountTier(minOrderAmount, amount, null, null, null, soldOut ? Boolean.TRUE : null,
                    null, null, own));
        }
        // 상시가 품절이면 살아 있는 선착순이 금액이 작아도 대표다. 둘 다 살아 있으면 큰 쪽(같으면 상시).
        boolean firstLeads = !first.soldOut && (soldOut || first.amount > amount);
        Offer lead = firstLeads ? first : this;
        // 오퍼 멤버십은 받을 수 있는 구간끼리만 견준다. 소진된 선착순의 "모름"이 배민클럽 전용 상시를
        // "누구나"로 바꿔 멤버십 필터와 배지를 빠뜨렸다(2026-10-15 리뷰, 두찜 배민).
        Membership merged = first.soldOut ? membership : soldOut ? first.membership
                : first.membership.restriction() < membership.restriction() ? first.membership : membership;
        return new Offer(platform, lead.amount, qualifier, status, lead.rawText, screenshotPath, capturedAt,
                lead.minOrderAmount, "exclusive", List.copyOf(ladder), conditions, expiresAt, lead.badge,
                soldOut && first.soldOut, lead.link, merged, fromBanner, firstLeads, certainty, kind,
                earlier(firstSeenAt, first.firstSeenAt), isNew, qualifiers, lead.linkSource, capturedOn,
                lead.via, lead.channel);
    }

    /** 구간에 적을 멤버십 키. 모르면 null(구간 칸이 비면 "모름"이다). */
    private static String tierKey(Membership m) {
        return m == null || m == Membership.UNKNOWN ? null : m.key();
    }

    /** 선착순 구간에 붙일 말. 조건 문구가 여는 시각(배지)을 안 담으면 앞에 붙인다. 지금 화면에 나가는 두 문구다. */
    private String firstComeNote() {
        if (conditions == null) return badge;
        if (badge == null || conditions.contains(badge)) return conditions;
        return badge + " " + conditions;
    }

    /** API가 응답을 만들 때 링크를 단다. 출처는 {@link LinkSource#ADDED}다. {@link FirstComeLinkFilter}가 쓴다. */
    public Offer withFilterLink(String v) {
        return new Offer(platform, amount, qualifier, status, rawText, screenshotPath, capturedAt, minOrderAmount,
                tierMode, tiers, conditions, expiresAt, badge, soldOut, v, membership, fromBanner, firstCome,
                certainty, kind, firstSeenAt, isNew, qualifiers, LinkSource.ADDED, capturedOn, via, channel);
    }

    /**
     * 소진으로 바꾼 복사본. 같은 쿠폰의 원장 관측이 오늘 소진이면 배너 오퍼도 소진이다
     * ({@code BrandComparisonService}의 선착순 소진 상속). {@link #withDetailFrom}은 소진을 병합하지 않는다 -
     * 금액이 다른 확정 레코드가 잘못 품절로 보이기 때문이다. 상속은 같은 금액일 때만 부르는 쪽이 지킨다.
     */
    public Offer asSoldOut() {
        if (soldOut) return this;
        return new Offer(platform, amount, qualifier, status, rawText, screenshotPath, capturedAt, minOrderAmount,
                tierMode, tiers, conditions, expiresAt, badge, true, link, membership, fromBanner, firstCome,
                certainty, kind, firstSeenAt, isNew, qualifiers, linkSource, capturedOn, via, channel);
    }

    /** 이력이 판정한 신규 여부를 단다. null = 모름. */
    public Offer withIsNew(Boolean v) {
        return new Offer(platform, amount, qualifier, status, rawText, screenshotPath, capturedAt, minOrderAmount,
                tierMode, tiers, conditions, expiresAt, badge, soldOut, link, membership, fromBanner, firstCome,
                certainty, kind, firstSeenAt, v, qualifiers, linkSource, capturedOn, via, channel);
    }

    /** 둘 중 이른 시각. 같은 쿠폰을 두 출처에서 합칠 때 처음 본 시각은 더 이른 쪽이다. 하나가 없으면 다른 쪽. */
    private static String earlier(String a, String b) {
        if (a == null) return b;
        if (b == null) return a;
        return a.compareTo(b) <= 0 ? a : b;
    }
}
