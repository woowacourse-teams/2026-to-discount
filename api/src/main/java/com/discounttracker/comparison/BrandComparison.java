package com.discounttracker.comparison;

import com.discounttracker.brand.Brand;
import com.discounttracker.offer.Offer;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * 브랜드 하나를 앱별로 비교한 결과. 화면의 카드 하나에 대응한다.
 *
 * <p>JSON으로 나가는 모양은 평평하다 — {@code name}, {@code category},
 * {@code searchAliases}, {@code links}, {@code maxConfirmedAmount},
 * {@code offers}. 내부에서 {@link Brand}를 들고 있다고 해서 응답까지 중첩되면
 * 프론트가 도메인 구조 변경에 끌려다니게 되므로, 내보낼 것만 골라 노출한다.
 *
 * @param maxHeldAmount 보류 오퍼 중 최고액. 확정이 없는 브랜드끼리 줄
 *                      세울 때만 쓰는 내부 값이라 응답에는 안 나간다.
 */
public record BrandComparison(
        @JsonIgnore Brand brand,
        Integer maxConfirmedAmount,
        @JsonIgnore Integer maxHeldAmount,
        List<Offer> offers,
        // 인기(PopularityIndex). 링크나 배너를 누른 서로 다른 방문자 수. popularity는 이번 주(7일),
        // popularityToday는 오늘(24시간). 프론트 정렬 "인기순"이 popularity를 쓴다. 0이면 기록 없음.
        int popularity,
        int popularityToday,
        // 그 전 24시간(24~48시간 전) 사람 수. 웹이 오늘 인기 순위의 등락을 센다(2026-10-14).
        int popularityYesterday,
        // 직전 갱신 때의 오늘 사람 수. 웹이 순위 등락을 센다(집계는 24시간, 등락은 갱신 주기, 2026-10-20).
        int popularityPrevious) {

    /** 비교 결과를 요청 사이에 들고 있으므로 오퍼 목록은 못 고치는 사본으로 둔다(#583). */
    public BrandComparison {
        offers = List.copyOf(offers);
    }

    public BrandComparison(Brand brand, Integer maxConfirmedAmount, Integer maxHeldAmount, List<Offer> offers) {
        this(brand, maxConfirmedAmount, maxHeldAmount, offers, 0, 0, 0, 0);
    }

    /** 카드 제목·로고 파일명이 쓰는 대표명. */
    @JsonProperty("name")
    public String name() {
        return brand.name();
    }

    /** 프론트 카테고리 필터용. 미분류면 null. */
    @JsonProperty("category")
    public String categoryKey() {
        return brand.category() == null ? null : brand.category().key();
    }

    /** 사용자가 대표명을 찾을 때 입력할 수 있는 한국어·영문 별칭. */
    @JsonProperty("searchAliases")
    public List<String> searchAliases() {
        return brand.searchAliases();
    }

    /** brands.yml의 짧은 이름. 카드 이름이 별칭 중 가장 짧은 것으로 줄어드는 대신 이것을 쓴다. 없으면 null. */
    @JsonProperty("shortName")
    public String shortName() {
        return brand.shortName();
    }

    /** 그 브랜드에만 있는 대표 메뉴명. 메뉴로 검색해도 브랜드가 나오게 한다. */
    @JsonProperty("menus")
    public List<String> menus() {
        return brand.menus();
    }

    /** 앱별 브랜드 쿠폰 바로가기. 플랫폼 키(ddangyo, baemin, ...) -> 링크. */
    @JsonProperty("links")
    public Map<String, String> links() {
        return brand.links();
    }

    private boolean hasConfirmed() {
        return maxConfirmedAmount != null;
    }

    /**
     * 확정 할인이 큰 브랜드부터. 확정이 아예 없는 브랜드는 전부 뒤로 밀고,
     * 그들끼리는 보류 금액이 큰 순으로 세운다.
     *
     * <p>확정 없는 브랜드를 뒤로 미는 건 "믿을 수 있는 큰 할인"이 이 화면의
     * 핵심 정보이기 때문이다. 보류 금액이 아무리 커도(배스킨라빈스 최대
     * 20,000원) 실제로 받을 수 있다는 보장이 없어 위로 올리면 오해를 준다.
     */
    public static Comparator<BrandComparison> byBestDiscount() {
        return Comparator
                .comparing((BrandComparison b) -> !b.hasConfirmed())
                .thenComparing(b -> -orZero(b.hasConfirmed()
                        ? b.maxConfirmedAmount : b.maxHeldAmount));
    }

    private static int orZero(Integer v) {
        return v == null ? 0 : v;
    }
}
