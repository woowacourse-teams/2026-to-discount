package com.discounttracker.push;

import java.util.List;

/** 구독 목록 조회 결과. 상태를 못 읽은 것과 구독이 0건인 것을 구조로 가른다(#572). */
public sealed interface SubscriptionsRead {
    /** 읽을 수 있었다. 목록이 비어 있으면 구독이 정말 없다. */
    record Read(List<PushSubscription> active) implements SubscriptionsRead {}

    /** 마지막 읽기 시도가 읽기 오류로 끝났다. 메모리 목록은 낡았을 수 있다. */
    record Unreadable() implements SubscriptionsRead {}
}
