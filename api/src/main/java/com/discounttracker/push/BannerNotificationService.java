package com.discounttracker.push;

import com.discounttracker.banner.Banner;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 배너 reload 때 알림 켜짐 상태만 푸시 상태 파일에 적는다. 사용자 알림은 신규 오퍼 하루 1건
 * ({@link NewOfferNotificationService})으로 바뀌어 배너 reload는 보내지 않는다.
 *
 * <p>지금 사용자에게 보내지 않는다. 배너 reload 때 {@code notify}, {@code notifyImmediately} 상태만 적는다.
 * 그래서 {@link ReloadResult}의 {@code immediateAllowed}는 늘 false, {@code immediateSent}는 늘 0이다.
 * 지우지 않는 이유: 사용자 결정 2026-12-24(#539).
 */
@Service
public class BannerNotificationService {
    private final PushStateStore store;

    public BannerNotificationService(PushStateStore store) {
        this.store = store;
    }

    public ReloadResult onReload(List<Banner> current) {
        Map<String, Boolean> notify = new LinkedHashMap<>();
        Map<String, Boolean> immediate = new LinkedHashMap<>();
        current.forEach(banner -> {
            notify.put(banner.id(), banner.notificationEnabled());
            immediate.put(banner.id(), banner.immediateNotificationRequested());
        });
        List<BannerNotificationState> activated = store.observe(notify, immediate);
        long requested = activated.stream().filter(BannerNotificationState::immediateRequested).count();
        return new ReloadResult(activated.size(), (int) requested, false, 0);
    }

    public record ReloadResult(int activated, int immediateRequested,
                               boolean immediateAllowed, int immediateSent) {}
}
