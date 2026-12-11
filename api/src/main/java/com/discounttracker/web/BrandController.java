package com.discounttracker.web;

import com.discounttracker.analytics.PopularityIndex;
import com.discounttracker.banner.BannerCatalog;
import com.discounttracker.comparison.BrandComparison;
import com.discounttracker.comparison.BrandComparisonService;
import com.discounttracker.offer.OfferRepository;
import com.discounttracker.push.BannerNotificationService;
import com.discounttracker.history.HistoryRepository;
import com.discounttracker.history.HistoryResponse;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api")
public class BrandController {

    private final BrandComparisonService service;
    private final OfferRepository offers;
    private final BannerCatalog banners;
    private final PopularityIndex popularity;
    private final BannerNotificationService notifications;
    private final HistoryRepository history;
    private final Clock clock;

    public BrandController(BrandComparisonService service, OfferRepository offers,
                           BannerCatalog banners, PopularityIndex popularity,
                           BannerNotificationService notifications,
                           HistoryRepository history, Clock clock) {
        this.clock = clock;
        this.history = history;
        this.service = service;
        this.offers = offers;
        this.banners = banners;
        this.popularity = popularity;
        this.notifications = notifications;
    }

    @GetMapping("/brands")
    public List<BrandComparison> brands() {
        return service.compare();
    }

    @GetMapping("/brands/{brand}/history")
    public ResponseEntity<HistoryResponse> history(@PathVariable String brand,
                                                   @RequestParam(defaultValue = "1m") String range) {
        try {
            return ResponseEntity.ok(HistoryResponse.of(history.current(), brand, range, LocalDate.now(clock)));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().build();
        }
    }

    /**
     * 모든 브랜드의 기록을 한 응답으로. 웹은 시트를 처음 열 때 한 번만 받아 둔다.
     * 브랜드별로 받으면 시트를 빨리 넘기는 사용자가 분당 제한(60건)에 걸렸다(2026-12-10, 1분 76건 → 429).
     * 1달 기준 압축 전 812KB, gzip 19KB(116개 브랜드 실측).
     */
    @GetMapping("/history")
    public ResponseEntity<Map<String, HistoryResponse>> allHistory(@RequestParam(defaultValue = "1m") String range) {
        try {
            var h = history.current();
            var today = LocalDate.now(clock);
            HistoryResponse.from(range, today); // 이력이 비어도 모르는 range는 400
            Map<String, HistoryResponse> out = new java.util.TreeMap<>();
            for (String brand : h.brands()) out.put(brand, HistoryResponse.of(h, brand, range, today));
            return ResponseEntity.ok(out);
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().build();
        }
    }

    /**
     * 재배포 없이 파일만 갈아끼웠을 때 부른다 — 오퍼(export.json)와
     * 배너(banners.yml) 둘 다 다시 읽는다. 배너 파일 경로를 jar 밖으로
     * 열어둔 의미가 여기 있다.
     *
     * <p>{@code banners}는 오늘 띄울 건수다 — 기간 밖인 것과 필수 값이 빠져
     * 건너뛴 것은 안 세므로, 방금 적은 배너가 여기 안 잡히면 날짜나 오타를
     * 의심하면 된다.
     */
    @PostMapping("/reload")
    public Map<String, Object> reload(HttpServletRequest request) {
        // Nginx 차단 한 겹에만 기대지 않는다. Nginx를 거친 요청은 X-Forwarded-For가 붙으므로,
        // 같은 서버에서 직접 부른 것(수집, 배포 스크립트)만 통과시킨다.
        if (!OpsAuth.isLoopback(request) || request.getHeader("X-Forwarded-For") != null)
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "서버 내부에서만 호출할 수 있습니다.");
        offers.reload();
        boolean historyOk = history.reload();
        popularity.reload();
        // 배너 파일이 깨져도 200을 돌려준다 — 오퍼는 멀쩡히 다시 읽혔고,
        // 배너는 부가 정보다. 대신 깨졌다는 사실을 응답에 실어 보낸다.
        // 건수만 보고 판단하게 두면 "이전 목록 그대로"와 "새 배너가 마침
        // 한 건"이 구분되지 않는다.
        boolean parsed = banners.reload();
        // 카탈로그에 없는 브랜드는 로고를 못 찾고 기존 브랜드 카드와도 안
        // 합쳐진다. 여태 이 목록을 응답에 싣기만 하고 bannersOk는 "YAML이
        // 읽혔나"만 봤다 — **알리면서 통과시켰다.**
        //
        // 2026-09-11~12에 세 번 통과했다: 제목과 내용이 다른 행사, 이름에
        // 낀 &amp;, 그리고 메뉴 행사가 브랜드로 등록된 것. 셋 다 화면에
        // 나간 뒤에 사람이 눈으로 찾았다. 초록불이 확인을 멈추게 한다.
        List<String> unknown = banners.unknownBrands();
        // 필수 필드가 빠진 항목도 같은 부류다 — 2026-09-18 platform 없는 배너.
        List<String> dropped = banners.dropped();
        // id가 겹치면 "이 id의 배너"가 파일 순서로 정해진다. 콘솔로 올릴 때는 막지만
        // 파일을 손으로 고치면 그 검사를 지나간다 - 여기서 한 번 더 막는다(2026-09-24).
        List<String> duplicateIds = banners.duplicateIds();
        boolean bannersOk = parsed && unknown.isEmpty() && dropped.isEmpty() && duplicateIds.isEmpty();
        BannerNotificationService.ReloadResult push = bannersOk
                ? notifications.onReload(banners.all())
                : new BannerNotificationService.ReloadResult(0, 0, false, 0);
        return Map.ofEntries(
                Map.entry("reloaded", offers.findAll().size()),
                Map.entry("historyOk", historyOk),
                Map.entry("banners", banners.active().size()),
                Map.entry("bannersOk", bannersOk),
                Map.entry("bannersParsed", parsed),
                Map.entry("unknownBrands", unknown),
                Map.entry("dropped", dropped),
                Map.entry("droppedReasons", banners.droppedReasons()),
                Map.entry("duplicateIds", duplicateIds),
                Map.entry("pushActivated", push.activated()),
                Map.entry("pushImmediateRequested", push.immediateRequested()),
                Map.entry("pushImmediateAllowed", push.immediateAllowed()),
                Map.entry("pushImmediateSent", push.immediateSent()));
    }
}
