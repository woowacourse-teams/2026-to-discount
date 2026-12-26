package com.discounttracker.comparison;

/** 다른 패키지의 시험이 {@link BrandComparisonService}의 계산 횟수를 읽게 하는 도우미(#583). */
public final class ComparisonProbe {
    private ComparisonProbe() {}

    public static int computations(BrandComparisonService service) {
        return service.computations();
    }
}
