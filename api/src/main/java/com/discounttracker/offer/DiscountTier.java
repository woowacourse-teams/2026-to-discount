package com.discounttracker.offer;

/**
 * 주문금액 구간별 차등 할인 한 칸 — "{@code minOrder}원 이상 주문 시 {@code amount}원".
 *
 * <p>목록 화면의 "최대 n원"이 실제로 무엇인지는 여기에 있다. 구간이 채워지면
 * 그 중 가장 큰 {@code amount}가 곧 그 "최대 n원"이다.
 *
 * <p>{@code percent}는 정률+상한 할인(예: "5%, 최대 3,000원")일 때만 채워지고,
 * 그때 {@code cap}이 그 상한액을 든다. {@code amount}는 어느 tier에서든
 * <b>이 문턱에서 실제 받는 금액</b>이다 — 정률이면 {@code minOrder × percent}를
 * 원 단위로 내린 값이고, {@code cap}에는 문턱보다 훨씬 큰 주문에서야 닿는다
 * (굽네치킨 요기요: 25,000원에 1,250원, 3,000원 상한은 60,000원 주문). 예전엔
 * {@code amount}가 상한을 겸해 정액 tier와 뜻이 달랐고 실제로 오독을 낳았다
 * (ADR-019).
 *
 * <p>{@code channel}은 같은 {@code minOrder}에 {@code amount}만 다른 두 구간이
 * 실은 구간 할인이 아니라 배달/포장/매장식사별로 금액이 다른 별개 쿠폰일 때만
 * 채워진다(땡겨요 바른치킨·도미노피자 실측, 2026-08-01).
 *
 * <p>{@code soldOut}은 이 구간이 지금 재고 소진으로 못 받는 상태일 때만
 * {@code true}. 카드 대표값({@link Offer#amount()})은 절대 품절 구간에서
 * 뽑지 않는다 — 원장 쪽에서 이미 살아있는 구간을 대표로 골라 넣는다
 * (쿠팡이츠 메가MGC커피 실측, 2026-08-03).
 *
 * <p>{@code expiresAt}(YYYY-MM-DD)은 이 구간만 따로 끝날 때 채운다. 한 브랜드에
 * 걸린 쿠폰들이 같은 날 끝난다는 보장이 없다 — 청년피자 땡겨요는 상시 5,000원과
 * 하루짜리 청피데이 9,000원이 한 레코드에 같이 있었고, 청피데이가 끝난
 * 2026-08-06에 레코드 단위 만료일만 보고 살아있는 5,000원까지 통째로 내려버렸다.
 * 비어 있으면 레코드의 {@link Offer#expiresAt()}를 따른다.
 *
 * <p>{@code note}는 <b>이 구간에만</b> 걸리는 짧은 조건이다("사용(발급X)
 * 선착순"). 오퍼 전체의 {@link Offer#conditions()}에 적으면 사다리 맨 아래
 * 한 번 찍혀 <b>모든 구간에 걸린 것처럼 보인다</b> — 2026-09-12 실측: 피자헛
 * 배민 카드에 10,000원(선착순 핫딜)·7,000원·6,000원 셋이 있는데 "사용(발급X)
 * 선착순"이 맨 아래 한 줄로 붙어, 선착순이 아닌 두 구간까지 그렇게 읽혔다.
 *
 * <p>채널과 같은 자리에 같은 결로 붙인다. 금액 옆에 있어야 어느 구간 얘기인지
 * 헷갈리지 않는다.
 *
 * <p>{@code qualifiers}는 {@code note}에 문장으로 적힌 구간 조건을 구조값으로 옮긴 것이다
 * (2026-11-07, 어휘는 계약 {@code tierQualifierVocabulary}: "첫 주문", "월 1회", "선착순").
 * 값이 없으면 null이고, null은 "모름"이다 - 조건이 없다는 뜻이 아니다. 오퍼 단위
 * {@link Offer#qualifiers()}와 같은 자리에서 구간 단위로 읽게 하려는 칸이며, {@code note}는
 * 사람이 읽는 문장으로 그대로 남는다.
 */
public record DiscountTier(Integer minOrder, Integer amount, Integer percent, Integer cap,
                           String channel, Boolean soldOut, String expiresAt, String note,
                           // 이 구간을 받는 데 필요한 멤버십(ADR-029). 채널처럼 같은
                           // 브랜드의 별개 쿠폰을 가르는 차원이다 — "3,000원 누구나"와
                           // "8,000원 배민클럽"이 한 오퍼 안에 구간 둘로 산다. tracker
                           // camelCase 원문("none"/"baeminClub"/…), 없으면 null.
                           String membership,
                           // 구간 조건의 구조값. note 문장의 짝이고 없으면 null(모름).
                           java.util.List<String> qualifiers) {

    /** 비교 결과를 요청 사이에 들고 있으므로 조건 목록은 못 고치는 사본으로 둔다(#583). null(모름)은 그대로. */
    public DiscountTier {
        qualifiers = qualifiers == null ? null
                : java.util.Collections.unmodifiableList(new java.util.ArrayList<>(qualifiers));
    }

    /** qualifiers 없는 구간. 허브·배너·선착순 붙이기에서 만들던 호출이 이쪽이다. */
    public DiscountTier(Integer minOrder, Integer amount, Integer percent, Integer cap,
                        String channel, Boolean soldOut, String expiresAt, String note,
                        String membership) {
        this(minOrder, amount, percent, cap, channel, soldOut, expiresAt, note, membership, null);
    }

    /** membership 없는 구간. 허브·배너에서 만드는 구간이 이쪽이다. */
    public DiscountTier(Integer minOrder, Integer amount, Integer percent, Integer cap,
                        String channel, Boolean soldOut, String expiresAt, String note) {
        this(minOrder, amount, percent, cap, channel, soldOut, expiresAt, note, null);
    }

    /** note도 membership도 없는 구간. */
    public DiscountTier(Integer minOrder, Integer amount, Integer percent, Integer cap,
                        String channel, Boolean soldOut, String expiresAt) {
        this(minOrder, amount, percent, cap, channel, soldOut, expiresAt, null, null);
    }

    /** 구조화된 멤버십. 구간에 값이 없으면 UNKNOWN. */
    public Membership membershipTier() {
        return Membership.from(membership);
    }
}
