package com.discounttracker.banner;

/** 다른 패키지의 시험이 {@link BannerCatalog#active()}의 계산 횟수를 읽게 하는 도우미(#583). */
public final class BannerProbe {
    private BannerProbe() {}

    public static int activeComputations(BannerCatalog catalog) {
        return catalog.activeComputations();
    }
}
