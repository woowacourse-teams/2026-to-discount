package com.discounttracker.analytics;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * 브랜드별 인기(2026-09-19, 정렬 "인기순"). 원장 이벤트(events.jsonl)에서 할인 링크나 배너를 누른
 * 사람 수를 브랜드별로 센다. 사람 키(ipHash)는 날짜가 바뀔 때와 서버를 새로 띄울 때(재시작, 배포, 무중단 배포의
 * 임시 인스턴스) 바뀐다(docs/ANALYTICS.md "사람 수로 세라"). 키가 같은 동안은 여러 번 눌러도 1이지만, 24시간 창도
 * 자정이나 배포를 걸치면 한 사람이 여럿으로 든다. 7일 창은 날짜별(재시작별) 사람 수의 합에 가깝다.
 * 세는 방법을 바꾸면 순위가 바뀌어 그대로 둔다(#539).
 *
 * <p>2026-10-14: 클릭·펼침 가중합(14일)에서 사람 수로 바꿨다. 가중합은 24시간 상위 5곳 중 둘이 사실상 한 사람의
 * 클릭이었다(피자헛 84%, 가마치통닭 80%). 기간은 둘이다 — 오늘(24시간)과 이번 주(7일). 하루 전 같은 기간과 상위 10곳이
 * 겹치는 비율이 24시간 41%, 7일 75%였다(6시간 이하는 23% 이하라 순위가 매번 뒤집힌다). 펼침은 사람이 고른 신호가
 * 약해 뺐다. 개발 접속(dev)과 크롤러(bot)는 뺀다.
 *
 * <p>표는 10분에 한 번, 그리고 reload 때 다시 센다. 원장은 처음 한 번만 다 읽고 그 뒤로는 새로 붙은 줄만
 * 읽는다(2026-10-14). 다시 셀 때마다 파일 전체(177MB, 34만 줄)를 읽어 10분마다 한 요청이 2초 늦었다.
 * 지난 7일의 누름만 메모리에 둔다(주 800건 남짓). 파일이 없거나 깨지면 빈 표다 — 인기순은 그때 0으로
 * 같은 값이 되어 다음 기준으로 넘어간다.
 */
@Component
public class PopularityIndex {

    private static final Logger log = LoggerFactory.getLogger(PopularityIndex.class);
    static final Duration DAY = Duration.ofHours(24);
    static final Duration WEEK = Duration.ofDays(7);
    private static final Duration REFRESH = Duration.ofMinutes(10);
    private static final Set<String> EVENTS = Set.of("offer_link_click", "banner_click");
    /** 덱 상한. 평소 주 800건 남짓이라 닿지 않는다. 공개 /api/events로 부풀려도 메모리가 이 이상 늘지 않는다. */
    static final int MAX_CLICKS = 50_000;

    private final EventLog eventLog;
    private final ObjectMapper mapper;
    private final Clock clock;
    private volatile Instant computedAt = Instant.EPOCH;

    private final EventLogSnapshot snapshot;   // null이면 꺼짐(지금까지와 같은 동작)
    private boolean restored;

    public PopularityIndex(EventLog eventLog, ObjectMapper mapper, Clock clock) {
        this(eventLog, mapper, clock, false);
    }

    @Autowired
    public PopularityIndex(EventLog eventLog, ObjectMapper mapper, Clock clock,
                           @Value("${analytics.snapshot.enabled:true}") boolean snapshotEnabled) {
        this.eventLog = eventLog;
        this.mapper = mapper;
        this.clock = clock;
        this.snapshot = snapshotEnabled ? new EventLogSnapshot(eventLog.files(), "popularity", 5) : null;  // 5: 자리를 파일마다(ADR-011), 2: 사람 키를 ipHash로(2026-11-26), 3: 오퍼 열쇠, 4: 글자 금액(2026-11-29)
    }

    /**
     * 지금 걸린 오퍼(앱|금액, {@link #offerKey})를 누른 사람만 센다. 내려간 오퍼나 금액이 바뀐 오퍼의 누름은 빠진다
     * (2026-11-29 사용자: 교촌치킨 배민 6천원을 보고 누른 것이지 4천원을 보고 누른 게 아니다). 금액 없는 누름(배너)은 센다.
     * 순서: 이번 주, 오늘, 그 전 24시간, 직전 갱신의 오늘. 직전 갱신의 오늘은 순위 등락용이고(2026-10-20 사용자)
     * 첫 계산에는 지금 값과 같다.
     * 이번 주 값은 날짜별(재시작별) 사람 수의 합에 가깝다. 사람 키(ipHash)는 날짜와 서버를 띄울 때마다 바뀌어
     * 한 사람이 여러 키로 들 수 있다. 오늘 값도 자정이나 배포를 걸치면 마찬가지다(#539).
     */
    public int[] liveCounts(String brand, Set<String> live) {
        return liveCounts(snapshot(), brand, live);
    }

    /**
     * 지금 쓸 인기 표. 10분이 지났으면 먼저 다시 센 뒤의 표다. 비교 결과를 들고 있는 쪽이 이 참조를 열쇠로 쓴다(#583):
     * 다시 셀 때마다 참조가 바뀌므로, 갱신이 {@link #liveCounts}가 불릴 때만 일어나는 것을 호출자가 잊어도 열쇠가 바뀐다.
     * 내용은 밖에서 읽거나 고치지 않는다. {@link #liveCounts(Object, String, Set)}에만 넘긴다.
     */
    public Object snapshot() {
        refreshIfStale();
        return byOffer;
    }

    /** 넘겨받은 표({@link #snapshot()})로 센다. 계산 도중 표가 바뀌어도 한 계산이 한 표만 본다. */
    @SuppressWarnings("unchecked")
    public int[] liveCounts(Object snapshot, String brand, Set<String> live) {
        Map<String, Map<String, Set<String>>>[] maps = (Map<String, Map<String, Set<String>>>[]) snapshot;
        int[] out = new int[maps.length];
        for (int i = 0; i < maps.length; i++) {
            Set<String> who = new HashSet<>();
            maps[i].getOrDefault(brand, Map.of()).forEach((key, people) -> {
                if (key.equals(ANY) || live.contains(key)) who.addAll(people);
            });
            out[i] = who.size();
        }
        return out;
    }

    /** 오퍼 하나의 열쇠. 누름의 platform·amount와 오퍼의 앱·금액이 같은 꼴이어야 한다. */
    public static String offerKey(String platform, Integer amount) {
        return platform + "|" + amount;
    }

    private static final String ANY = "*";
    @SuppressWarnings("unchecked")
    private volatile Map<String, Map<String, Set<String>>>[] byOffer = new Map[]{Map.of(), Map.of(), Map.of(), Map.of()};

    /** 누름 한 건. 7일이 지나면 버린다. visitor는 사람 키(ipHash, 없으면 visitorId)다. offer는 {@link #offerKey}, 모르면 ANY. */
    private record Click(Instant at, String brand, String visitor, String offer) {
    }

    private final java.util.ArrayDeque<Click> clicks = new java.util.ArrayDeque<>();
    private EventLogPosition position = new EventLogPosition(null);
    private long erasures;

    public synchronized void reload() {
        Instant now = clock.instant();
        Instant weekSince = now.minus(WEEK);
        Instant daySince = now.minus(DAY);
        Instant prevSince = now.minus(DAY.multipliedBy(2));
        if (!restored) {
            restored = true;
            restore();
        }
        try {
            // 7일 창이라 여드레 앞 하루 파일부터만 연다. 방문자 표는 쓰지 않는다.
            LocalDate from = LocalDate.ofInstant(weekSince, VisitorTable.KST).minusDays(1);
            if (!eventLog.readNew(position, from, this::add)) {     // 원장을 갈아끼웠다
                clicks.clear();
                position = new EventLogPosition(null);
                eventLog.readNew(position, from, this::add);
            }
        } catch (IOException e) {
            // 읽은 데까지는 자리와 맞으므로 두고 다음 갱신에서 이어 읽는다.
            log.warn("원장을 끝까지 읽지 못해 읽은 데까지로 인기 점수를 낸다: {}", e.toString());
        }
        // 원장은 대개 시간순이지만 늦게 온 배치가 섞일 수 있어 앞에서 끊지 않고 전부 본다(800건 남짓).
        clicks.removeIf(c -> c.at().isBefore(weekSince));
        // 10분에 한 번 도는 reload마다 쓴다. 7일 안 누름만이라 작다(주 800건 남짓).
        if (snapshot != null) snapshot.save(position, erasures, state());
        Map<String, Map<String, Set<String>>> weekO = new HashMap<>(), dayO = new HashMap<>(), prevO = new HashMap<>();
        for (Click c : clicks) {
            put(weekO, c);
            if (!c.at().isBefore(daySince)) {
                put(dayO, c);
            } else if (!c.at().isBefore(prevSince)) {
                put(prevO, c);
            }
        }
        Map<String, Map<String, Set<String>>> beforeO = byOffer[1];
        boolean first = computedAt.equals(Instant.EPOCH);
        @SuppressWarnings("unchecked")
        Map<String, Map<String, Set<String>>>[] next = new Map[]{weekO, dayO, prevO, first ? dayO : beforeO};
        byOffer = next;
        computedAt = clock.instant();
    }

    /** 서버가 뜨자마자 한 번 센다. 안 하면 첫 화면을 연 방문자가 원장 전체 읽기를 치른다. */
    @EventListener(ApplicationReadyEvent.class)
    public synchronized void warmUp() {
        long t = System.nanoTime();
        reload();
        log.info("인기 표 첫 계산 {}ms, 지난 7일 누름 {}건", (System.nanoTime() - t) / 1_000_000, clicks.size());
    }

    private void restore() {
        if (snapshot == null) return;
        try {
            erasures = eventLog.files().erasures();
        } catch (IOException | RuntimeException e) {
            log.warn("지운 횟수를 읽지 못해 인기를 처음부터 센다: {}", e.toString());
            return;
        }
        EventLogSnapshot.Loaded saved = snapshot.load();
        if (saved == null) return;
        try {
            java.util.List<Click> loaded = new java.util.ArrayList<>();
            for (JsonNode c : saved.state().path("clicks")) {
                loaded.add(new Click(Instant.parse(c.get(0).asString()), c.get(1).asString(), c.get(2).asString(),
                        c.size() > 3 ? c.get(3).asString() : ANY));
            }
            clicks.addAll(loaded);
            position = saved.position();
            log.info("인기 스냅샷에서 이어 읽는다: 누름 {}건", loaded.size());
        } catch (RuntimeException e) {
            log.warn("인기 스냅샷 내용이 깨져 처음부터 읽는다: {}", e.toString());
            clicks.clear();
        }
    }

    private JsonNode state() {
        tools.jackson.databind.node.ObjectNode st = EventLogSnapshot.MAPPER.createObjectNode();
        tools.jackson.databind.node.ArrayNode arr = st.putArray("clicks");
        for (Click c : clicks) arr.addArray().add(c.at().toString()).add(c.brand()).add(c.visitor()).add(c.offer());
        return st;
    }

    private void add(String line) {
        // 원장 대부분은 누름이 아니다(34만 줄 중 주 800건). JSON을 풀기 전에 글자로 먼저 거른다.
        if (!line.contains("_click\"")) return;
        JsonNode n;
        try {
            n = mapper.readTree(line);
        } catch (JacksonException e) {
            return;                                                 // 깨진 줄 하나가 표 전체를 막지 않는다
        }
        String event = n.path("event").asString(null);
        if (event == null || !EVENTS.contains(event)) return;
        // 개발 접속과 크롤러는 다른 집계처럼 뺀다(SurveyEligibility와 같은 판정, 2026-10-14).
        if (n.path("dev").asBoolean(false) || n.hasNonNull("bot")) return;
        String brand = n.path("props").path("brand").asString(null);
        if (brand == null || brand.isBlank() || "none".equals(brand)) return;
        String visitor = n.path("visitorId").asString(null);
        if (visitor == null || visitor.isBlank()) return;
        // visitorId는 클라이언트가 지어 보낸다. 한 IP가 id만 바꿔 순위를 부풀리지 못하게 서버가 매긴 ipHash로 센다.
        // ponytail: 같은 공유기 뒤 여러 사람은 한 명으로 센다. 순위가 덜 민감해질 뿐이다.
        String ip = n.path("ipHash").asString(null);
        String person = ip == null || ip.isBlank() ? visitor : "ip:" + ip;
        Instant at = parse(n.path("ts").asString(null));
        if (at == null || at.isBefore(clock.instant().minus(WEEK))) return;
        if (clicks.size() >= MAX_CLICKS) clicks.pollFirst();
        JsonNode props = n.path("props");
        String platform = props.path("platform").asString(null);
        // 서버가 속성 값을 글자로 바꿔 적는다("amount":"6000"). 숫자로 읽히는 것만 오퍼 열쇠로 쓴다.
        String amount = props.path("amount").asString("");
        String offer = "offer_link_click".equals(event) && platform != null && amount.matches("\\d+")
                ? offerKey(platform, Integer.valueOf(amount)) : ANY;
        clicks.add(new Click(at, brand, person, offer));
    }

    private boolean stale() {
        return Duration.between(computedAt, clock.instant()).compareTo(REFRESH) > 0;
    }

    private void refreshIfStale() {
        if (stale()) {
            // 읽기 둘이 동시에 낡음을 보고 연달아 다시 세면 직전 값이 방금 센 값으로 덮여 등락이 사라진다(CodeRabbit).
            // 잠근 안에서 한 번 더 본다.
            synchronized (this) {
                if (stale()) reload();
            }
        }
    }

    private static void put(Map<String, Map<String, Set<String>>> m, Click c) {
        m.computeIfAbsent(c.brand(), k -> new HashMap<>()).computeIfAbsent(c.offer(), k -> new HashSet<>()).add(c.visitor());
    }

    private static Instant parse(String ts) {
        if (ts == null) return null;
        try {
            return OffsetDateTime.parse(ts).toInstant();
        } catch (DateTimeParseException e) {
            return null;
        }
    }
}
