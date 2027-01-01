package com.discounttracker.analytics;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;

/** 쿠폰 설문과 별도로 집계한다. 재기동 시 방문자 표와 원장부터 복원하고 이후에는 새 줄만 읽는다. */
@Service
public class PmfSurveyService {
    public static final String ID = "pmf-2026-11";
    static final Set<String> CHOICES = Set.of("very_disappointed", "somewhat_disappointed", "not_disappointed", "no_longer_using");
    static final Map<String, Set<String>> OPTIONS = Map.of(
            "benefit", Set.of("new_discounts", "compare_apps", "save_money", "conditions", "no_benefit", "other"),
            "missing", Set.of("few_discounts", "expired", "hard_to_find", "conditions", "small_discount", "none", "other"));
    static final Duration REASK_AFTER = Duration.ofDays(56);   // 8주
    static final int IMPRESSION_CAP = 3;                        // 상한
    static final Duration REST = Duration.ofDays(14);           // 쉬는 기간
    private static final ZoneId KST = ZoneId.of("Asia/Seoul");
    private record Core(String session, Instant at) {}
    private static final class User {
        boolean dev;
        boolean dismissed;
        int answeredRounds;
        Instant lastAnsweredAt;
        String followUpSession;
        String choice;
        boolean followUpSaved;
        final Map<String, Instant> sessions = new HashMap<>();
        /** 마지막 응답 뒤 안내가 보인 세션과 그 첫 시각. */
        final Map<String, Instant> shown = new HashMap<>();
        final List<Core> core = new ArrayList<>();
    }
    private final EventLog log;
    private final AnalyticsEventService events;
    private final ObjectMapper mapper;
    private final Clock clock;
    private final boolean enabled;
    private final boolean local;
    private Map<String, User> users = new HashMap<>();
    private EventLogPosition position;

    public PmfSurveyService(EventLog log, AnalyticsEventService events, ObjectMapper mapper, Clock clock,
                            @Value("${discount.pmf.enabled:false}") boolean enabled, Environment env) {
        this.log = log;
        this.events = events;
        this.mapper = mapper;
        this.clock = clock;
        this.enabled = enabled;
        this.local = env.acceptsProfiles(Profiles.of("local"));
    }

    public record Status(String surveyId, boolean enabled, boolean eligible, String state, int round) {}

    public synchronized Status status(String visitor, String session) {
        if (!enabled) return new Status(ID, false, false, "closed", 0);
        catchUp();
        User u = users.get(visitor);
        int answered = u == null ? 0 : u.answeredRounds;
        boolean base = base(visitor, session);
        boolean resting = base && resting(u, session);
        boolean eligible = base && !resting;
        String state = u != null && u.dismissed ? "dismissed"
                : u != null && answered > 0 && !reaskDue(u) ? "answered"
                : resting ? "resting" : "available";
        return new Status(ID, true, eligible, state, eligible ? answered + 1 : answered);
    }

    private boolean reaskDue(User u) {
        return u.answeredRounds == 0
                || (u.lastAnsweredAt != null && !clock.instant().isBefore(u.lastAnsweredAt.plus(REASK_AFTER)));
    }

    private boolean qualifies(String visitor, String session) {
        return base(visitor, session) && !resting(users.get(visitor), session);
    }

    /** 2-3의 1~4번: 안내 쉼을 뺀 대상 조건. */
    private boolean base(String visitor, String session) {
        if (!validId(visitor) || !validId(session)) return false;
        User u = users.get(visitor);
        if (u == null || u.dismissed || (u.dev && !(local && visitor.startsWith("pmf_demo_")))) return false;
        if (!reaskDue(u)) return false;
        Instant start = u.sessions.get(session);
        if (start == null || start.isAfter(clock.instant())) return false;
        Instant cutoff = clock.instant().minus(Duration.ofDays(14));
        return u.core.stream().anyMatch(c -> !c.at().isBefore(cutoff) && c.at().isBefore(start) && !session.equals(c.session())
                && (u.lastAnsweredAt == null || c.at().isAfter(u.lastAnsweredAt)));
    }

    /** 안내가 보인 서로 다른 세션 3개를 한 묶음으로 세고, 3번째 세션 시각부터 REST 동안 쉰다. 묶음이 지나면 다시 0부터. */
    private boolean resting(User u, String session) {
        Instant restEnd = null;
        Set<String> group = new HashSet<>();
        var ordered = u.shown.entrySet().stream()
                .sorted(Map.Entry.<String, Instant>comparingByValue().thenComparing(Map.Entry.comparingByKey())).toList();
        for (var e : ordered) {
            if (restEnd != null) {
                if (e.getValue().isBefore(restEnd)) continue;
                restEnd = null;
                group.clear();
            }
            group.add(e.getKey());
            if (group.size() == IMPRESSION_CAP) restEnd = e.getValue().plus(REST);
        }
        return restEnd != null && clock.instant().isBefore(restEnd) && !group.contains(session);
    }

    /** 판정부터 기록까지 파일 잠금으로 묶어 배포 중 여러 JVM의 중복 응답도 막는다. */
    public synchronized String finish(String visitor, String session, String surveyId, boolean dismiss,
                                       String choice, Map<String, String> answers, String ipHash, Integer round) {
        return save(visitor, session, surveyId, dismiss, false, choice, answers, ipHash, round);
    }

    public synchronized String followUp(String visitor, String session, String surveyId,
                                        String choice, Map<String, String> answers, String ipHash, Integer round) {
        return save(visitor, session, surveyId, false, true, choice, answers, ipHash, round);
    }

    private String save(String visitor, String session, String surveyId, boolean dismiss, boolean followUp,
                        String choice, Map<String, String> answers, String ipHash, Integer round) {
        if (!ID.equals(surveyId)) return "unknown_survey";
        if (!enabled) return "closed";
        if (!dismiss && !validAnswers(choice, answers)) return "invalid_answer";
        if (followUp && (answers == null || OPTIONS.keySet().stream().noneMatch(key -> answers.get(key) != null))) {
            return "invalid_answer";
        }
        try {
            var lockPath = log.path().toAbsolutePath().resolveSibling("pmf-survey.lock");
            Files.createDirectories(lockPath.getParent());
            try (var channel = FileChannel.open(lockPath, StandardOpenOption.CREATE, StandardOpenOption.WRITE);
                 var ignored = channel.lock()) {
                catchUp();
                User u = users.get(visitor);
                int answered = u == null ? 0 : u.answeredRounds;
                int lineRound = answered + 1;
                if (followUp) {
                    if (u == null || !session.equals(u.followUpSession) || !choice.equals(u.choice)) return "not_eligible";
                    if (round != null && round != answered) return "not_eligible";
                    if (u.followUpSaved) return "followup_saved";
                    lineRound = answered;
                } else {
                    if (u != null && u.dismissed) return "dismissed";
                    if (round != null && round != lineRound) return "answered";
                    if (!qualifies(visitor, session)) return answered > 0 ? "answered" : "not_eligible";
                }
                Map<String, String> props = new LinkedHashMap<>();
                props.put("surveyId", ID);
                props.put("rewarded", "false");
                props.put("round", String.valueOf(lineRound));
                if (!dismiss) {
                    props.put("choice", choice);
                    if (answers != null) OPTIONS.forEach((key, values) -> {
                        String value = answers.get(key);
                        if (value != null) {
                            props.put("q_" + key, value);
                            String text = answers.get(key + "_text");
                            if ("other".equals(value) && text != null && !text.isBlank()) {
                                props.put("q_" + key + "_text", SurveyText.clean(text));
                            }
                        }
                    });
                }
                // 완료는 원장 기록 성공 뒤에만 표시한다. 보상 없는 설문에는 쿠폰 예외 처리가 필요 없다.
                String event = followUp ? "survey_followup_answer" : dismiss ? "survey_closed" : "survey_answer";
                events.append(List.of(VisitEvent.server(nowKst(clock), event,
                        visitor, session, props, ipHash, local && visitor.startsWith("pmf_demo_") ? true : null)));
                catchUp();
                return "ok";
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** 원장 줄의 시각. 초까지 늘 적는다(Instant.parse가 초 없는 값을 못 읽는다). */
    static String nowKst(Clock clock) {
        return OffsetDateTime.ofInstant(clock.instant(), KST).withNano(0).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME);
    }

    static boolean validAnswers(String choice, Map<String, String> answers) {
        if (!CHOICES.contains(choice == null ? "" : choice)) return false;
        if (answers == null) return true;
        Set<String> allowed = Set.of("benefit", "benefit_text", "missing", "missing_text");
        if (!allowed.containsAll(answers.keySet())) return false;
        for (var entry : OPTIONS.entrySet()) {
            String value = answers.get(entry.getKey());
            String text = answers.get(entry.getKey() + "_text");
            if (value != null && !entry.getValue().contains(value)) return false;
            if ("other".equals(value) && text != null && text.length() > SurveyText.MAX) return false;
            if (text != null && !"other".equals(value)) return false;
        }
        return true;
    }

    private void catchUp() {
        try {
            if (position == null) start();
            if (!log.readNew(position, null, this::add)) {
                start();
                if (!log.readNew(position, null, this::add)) throw new IOException("원장이 읽는 중에 바뀌었다");
            }
        } catch (IOException e) {
            // 미관측을 대상 아님으로 둔갑시키지 않는다. 조회 실패는 API 오류로 전달한다.
            throw new UncheckedIOException(e);
        }
    }

    /**
     * 방문자 표에 굳은 답과 닫음에서 시작한다. 표를 못 읽으면 던지고 지금 집계를 그대로 둔다.
     * 답한 때는 날짜만 남아 그날의 끝으로 본다. 원본을 지운 날은 다시 묻는 간격(8주)보다 오래돼 판정이 달라지지 않는다.
     */
    private void start() throws IOException {
        VisitorTable table = VisitorTable.load(log.files());
        Map<String, User> loaded = new HashMap<>();
        table.rows().forEach((id, row) -> {
            if (!validId(id) || !(row.dev() || row.pmfClosed() || row.pmfRounds() > 0)) return;
            User u = new User();
            u.dev = row.dev();
            u.dismissed = row.pmfClosed();
            u.answeredRounds = row.pmfRounds();
            if (row.pmfLast() != null) u.lastAnsweredAt = row.pmfLast().plusDays(1).atStartOfDay(KST).toInstant().minusMillis(1);
            loaded.put(id, u);
        });
        users = loaded;
        position = new EventLogPosition(table.through());
    }

    private void add(String line) {
        JsonNode n;
        try { n = mapper.readTree(line); } catch (tools.jackson.core.JacksonException e) { return; }
        if (n == null || !n.isObject()) return;
        String visitor = n.path("visitorId").asString("");
        if (!validId(visitor) || n.hasNonNull("bot")) return;
        User u = users.get(visitor);
        if (u == null) {
            // SurveyEligibility와 같은 상한. 넘으면 처음 보는 번호만 받지 않는다(대상 아님).
            if (users.size() >= SurveyEligibility.MAX_VISITORS) return;
            users.put(visitor, u = new User());
        }
        u.dev |= n.path("dev").asBoolean(false);
        String event = n.path("event").asString("");
        JsonNode props = n.path("props");
        String session = n.path("sessionId").asString("");
        Instant at;
        try { at = OffsetDateTime.parse(n.path("ts").asString("")).toInstant(); } catch (RuntimeException e) { at = null; }
        if (ID.equals(props.path("surveyId").asString(""))) {
            if ("survey_closed".equals(event)) {
                u.dismissed = true;
                u.followUpSession = null;
            }
            if ("survey_answer".equals(event)) {
                u.answeredRounds = Math.max(u.answeredRounds, round(props));
                if (at != null && (u.lastAnsweredAt == null || at.isAfter(u.lastAnsweredAt))) u.lastAnsweredAt = at;
                if (u.lastAnsweredAt != null) { Instant last = u.lastAnsweredAt; u.shown.values().removeIf(t -> !t.isAfter(last)); }
                u.choice = props.path("choice").asString("");
                u.followUpSession = props.hasNonNull("q_benefit") || props.hasNonNull("q_missing") ? null : session;
                u.followUpSaved = false;
            }
            if ("survey_followup_answer".equals(event)) u.followUpSaved = true;
            if ("survey_interaction".equals(event) && "assigned".equals(props.path("action").asString("")) && at != null
                    && validId(session) && (u.lastAnsweredAt == null || at.isAfter(u.lastAnsweredAt))) {
                u.shown.merge(session, at, (a, b) -> a.isBefore(b) ? a : b);
            }
        }
        if (at == null || !validId(session)) return;
        Instant cutoff = clock.instant().minus(Duration.ofDays(14));
        if (at.isAfter(clock.instant())) return;
        u.sessions.merge(session, at, (a, b) -> a.isBefore(b) ? a : b);
        if (!at.isBefore(cutoff) && Set.of("offer_link_click", "banner_click").contains(event)) u.core.add(new Core(session, at));
        u.core.removeIf(c -> c.at().isBefore(cutoff));
    }

    /** props.round가 없거나 깨졌거나 1 미만이면 1회차(옛 줄과 같은 취급). */
    private static int round(JsonNode props) {
        try { return Math.max(1, Integer.parseInt(props.path("round").asString("").trim())); }
        catch (NumberFormatException e) { return 1; }
    }

    static boolean validId(String value) {
        return value != null && value.matches("[a-zA-Z0-9_-]{1,100}");
    }
}
