# 544. PMF 설문 회차, 이어지는 이유 문항, 안내 횟수 상한

상태: 구현 전 설계 검토

기준일: 2026-12-24 · 이슈 #544 · 기존 설계 `docs/design/pmf-survey.md`

## 1. 결론

- 같은 설문 ID(`pmf-2026-11`)를 유지하고 응답에 `round`(회차)를 붙인다. 회차 판정, 다시 묻기 8주, 안내 상한 3번 뒤 14일 쉼은 전부 서버가 원장으로 판정한다. 웹은 서버 답을 따른다.
- 닫기는 지금처럼 영구다. 닫기 확인 문구("다시 표시되지 않습니다")는 그대로 참이라 바꾸지 않는다.
- 이유 문항은 첫 문항 답 직후 같은 자리에 하나만 바로 보이고 `건너뛰기`로 넘길 수 있다. 서버의 `/follow-up` 경로와 검증은 그대로 쓴다.
- PMF 서버 이벤트의 `ts`는 UTC(`...Z`)다. `scripts/experiments.py`가 `ts[:10]`을 날짜로 쓴다. 새 줄은 서버가 `+09:00`으로 쓰고, 스크립트는 파싱 뒤 한국 날짜로 바꾼다. 쌓인 줄은 고치지 않는다.
- 순서: API 먼저(웹이 옛 모양이어도 동작이 그대로), 그다음 웹(프리뷰와 승인 뒤 병합).

## 2. 지금 동작 (관측)

| 무엇 | 자리 | 동작 |
| --- | --- | --- |
| 1인 1회 | `PmfSurveyService.add`, `save` | `survey_answer`나 `survey_closed`가 한 줄이라도 있으면 `u.terminal`이 서고 영영 대상 아님 |
| 브라우저 종료 기억 | `web/src/pmfSurvey.js` `terminalState` | `localStorage`의 `dk_survey_pmf-2026-11`이 `answered`/`dismissed`면 서버에 묻지도 않음 |
| 안내 반복 | `qualifies` | 최근 14일 핵심 행동 + 이후 다른 세션이면 방문마다 `eligible=true`. 횟수 상한 없음 |
| 추가 문항 | `SurveyCard.jsx` 239행, `useSurvey.openFollowUp` | 인라인 답 뒤 버튼을 눌러야 모달로 두 문항(`benefit`, `missing`)이 열림 |
| 응답 시각 | `PmfSurveyService` 127행, `PmfSurveyDemoController` 24행 | `clock.instant().toString()` → `2026-12-24T00:30:00Z` |

`ts[:10]`을 날짜로 쓰는 자리 전수(저장소 전체 `slice(0, 10)`, `substring(0, 10)`, `[:10]` 검색 결과):

| 자리 | PMF 줄을 읽나 | 판단 |
| --- | --- | --- |
| `scripts/experiments.py` 135행(`until` 절단), 177행(`day`) | 예. 원장 전체를 읽어 `v.days`, `rows`의 날짜로 씀 | 고친다. 한국 0~9시 응답이 전날로 들어간다 |
| `api/.../SurveyEligibility.java` 287행 | 쿠폰 설문 접속일 집계. PMF 줄도 같은 원장이라 들어온다 | 고친다. 같은 방문자의 접속일이 하루 더 늘 수 있다 |
| `api/README.md` 197행, ADR-005 61행 `jq .ts[0:10]` | `page_view`만. 브라우저 이벤트는 `EventController`가 `OffsetDateTime.now()`(서버 시간대)로 씀 | 이번 범위 아님. 서버 시간대가 KST라는 전제는 이번에 확인하지 않았다(미해결 3) |
| `web/scripts/prerender.mjs`, `PriceChart.jsx`, `filters.js` | 할인 데이터 날짜. PMF 무관 | 해당 없음 |

## 3. 변경 전파

`docs/CHANGE-PROPAGATION.md`에서 걸리는 묶음과 처리:

- **7. 행동 이벤트**: 새 이벤트 이름은 만들지 않는다. 기존 `survey_interaction`에 `action` 값(`followup_skipped`)만 더한다. 허용 목록과 대조 스크립트는 그대로 초록이어야 한다. 구현자는 `verify-analytics-event-contract.mjs`를 돌린다.
- **8. 저장소 경계와 배포 순서**: API 먼저, 웹 나중. 웹은 `preview/` 프리뷰와 승인 뒤 main.
- **6. 화면 글자**: 새 문구(`건너뛰기`, 이유 문항 제목 재사용 여부)는 세션이 정하지 않는다. 후보는 미해결 1에 두고 개발자가 정한다.
- **10. 설문 설정**: 쿠폰 설문(`SurveySettings`) 묶음이다. 이번 변경은 PMF 상수만 다루므로 넣지 않는다. 회차 간격, 상한을 운영 콘솔 칸으로 만들지 않는 이유는 7절.
- **9. 새 파일**: 새 웹 테스트 파일을 만들면 `web/package.json` `test` 사슬과 `docs/PROJECT-STRUCTURE.md` 재생성.

## 4. 원장 의미 (쌓인 응답은 그대로)

- `round` 속성이 없는 `survey_answer`, `survey_closed`, `survey_followup_answer`는 1회차다. 지금까지 쌓인 줄은 전부 1회차가 된다. 줄을 다시 쓰지 않는다.
- 새 줄에는 서버가 `props.round`를 문자열(`"1"`, `"2"`, …)로 넣는다. 기존 props가 문자열 맵이라 같은 꼴로 둔다.
- `survey_closed`가 한 번이라도 있으면 그 방문자는 끝이다(어느 회차에서 닫았든).
- 같은 방문자의 회차 n 응답은 원장에 한 줄만 있다. 두 번째 요청은 파일 잠금 안에서 거절된다(지금 구조 유지).

## 5. 서버 설계 (`PmfSurveyService`, `SurveyController`)

### 5-1. 상수

```java
static final Duration REASK_AFTER = Duration.ofDays(56);   // 8주
static final int IMPRESSION_CAP = 3;                        // 상한
static final Duration REST = Duration.ofDays(14);           // 쉬는 기간
```

설정 파일로 빼지 않는다(7절).

### 5-2. `User` 상태 바꿈

`terminal` 하나를 다음으로 나눈다.

- `boolean dismissed`
- `int answeredRounds` — 본 회차 중 가장 큰 값(없으면 0)
- `Instant lastAnsweredAt` — 마지막 `survey_answer` 시각
- `List<Shown> shown` — 마지막 응답 뒤 안내가 보인 세션과 시각(아래 5-4)

`followUpSession`, `choice`, `followUpSaved`는 마지막 회차 기준으로 그대로 둔다. 새 `survey_answer`를 읽을 때 `followUpSaved=false`로 되돌리는 지금 코드가 회차마다 맞는 동작이다.

### 5-3. 판정 `qualifies`

순서대로, 하나라도 아니면 `false`.

1. 지금 조건(유효 ID, 개발 트래픽 제외, 세션 시작 시각, 최근 14일 핵심 행동이 이 세션보다 앞선 다른 세션에 있음).
2. `dismissed`가 아님.
3. `answeredRounds == 0` 이거나 `now - lastAnsweredAt >= REASK_AFTER`.
4. 회차 2 이상이면 핵심 행동이 `lastAnsweredAt` 뒤에 있어야 한다(8주 전 행동으로 다시 묻지 않는다. 14일 창이라 사실상 자동으로 참이지만 조건으로 적어 둔다).
5. 안내 쉼이 아님(5-4).

### 5-4. 안내 횟수

- "보인 한 번" = 원장의 `survey_interaction`, `props.surveyId == ID`, `props.action == "assigned"`인 줄의 서로 다른 `sessionId` 하나. 웹은 대상 판정을 받은 페이지에서 이 이벤트를 한 번 쏜다(`useSurveyCheck`). 인라인과 도크 둘 다 쏘고, 화면 문구와 무관한 구조 신호다.
- 세는 범위: 마지막 응답 시각(`lastAnsweredAt`, 없으면 처음) 뒤의 줄만.
- 쉼: 세는 범위 안에서 시간순으로 3번째 세션의 시각을 `t3`라 하면 `now < t3 + REST` 동안 `eligible=false`. 14일이 지나면 셈을 그 뒤부터 다시 0으로 시작한다(그다음 3번 → 다시 14일). 즉 묶음 단위로 센다.
- 지금 세션이 이미 센 세션 중 하나면 쉬지 않는다(같은 세션 새로고침에서 갑자기 사라지지 않게). 3번째 세션 안에서는 계속 보인다.
- 오래된 줄 정리: `shown`은 마지막 응답 뒤만 들고, 응답을 읽으면 비운다.

### 5-5. 응답 접수 `save`

- 요청 본문 `Submission`에 `Integer round`(선택)를 더한다.
- 잠금 안에서 `expected = answeredRounds + 1`을 계산한다.
  - 응답: `dismissed`면 `"dismissed"`(409). `qualifies`가 아니고 `answeredRounds>0`이면 `"answered"`(409), 그 밖은 `"not_eligible"`(409). `round`가 왔는데 `expected`와 다르면 `"answered"`(409). `round`가 없으면 `expected`로 본다(옛 웹 호환).
  - 닫기: `dismissed`면 `"dismissed"`. 대상일 때만 받는다(지금과 같음). 줄에 `round=expected`.
  - 추가 문항: 지금 검사에 더해 `round`가 왔으면 `answeredRounds`와 같아야 한다. 줄에 `round=answeredRounds`.
- 이렇게 하면 탭 두 개에서 같은 회차를 두 번 내도 두 번째는 원장에 이미 회차 n이 있어 거절된다.

### 5-6. 조회 응답 모양 (먼저 고정)

`GET /api/survey?surveyId=pmf-2026-11&visitorId=…&sessionId=…`

```json
{"surveyId": "pmf-2026-11", "enabled": true, "eligible": true, "state": "available", "round": 2}
```

- `state`: `"closed"`(설문 꺼짐) | `"dismissed"` | `"answered"`(답했고 다음 회차 전) | `"resting"`(상한으로 쉼) | `"available"`.
  - `available`과 `eligible=false`의 조합은 지금처럼 "page_view 도착 대기"를 뜻한다. 웹 `awaitingPageView`가 이것만 재시도한다. 쉼을 `available`로 내면 웹이 5번 헛재시도하므로 `resting`을 따로 둔다.
  - 8주가 지나 다시 물을 차례인 응답자는 `available`이다.
- `round`: `eligible`일 때 이번에 받을 회차(`answeredRounds+1`). 아니면 마지막 회차(0일 수 있음). 정수.
- POST 응답 모양은 그대로(`{"ok", "state"}`).
- 키 집합을 `PmfSurveyControllerTest`에서 고정한다.

### 5-7. 시각

- `VisitEvent.server`에 넘기는 `ts`를 `OffsetDateTime.ofInstant(clock.instant(), ZoneId.of("Asia/Seoul")).toString()`으로 바꾼다(`PmfSurveyService`, `PmfSurveyDemoController`).
- 읽는 쪽 `Instant.parse`는 오프셋이 붙은 값도 받는다(JDK 12+). `Z` 줄과 `+09:00` 줄이 섞인 원장에서 판정이 같아야 한다 — 시험으로 박는다.
- `SurveyEligibility` 287행: `ts.substring(0,10)` 대신 `OffsetDateTime.parse(ts)`를 `Asia/Seoul` 날짜로 바꾼다. 파싱 실패는 지금처럼 그 줄의 날짜만 건너뛴다(`Instant`/`OffsetDateTime` 파싱 실패는 `DateTimeParseException`, Jackson 오류 아님).

## 6. 웹 설계

### 6-1. 브라우저 기억 (`pmfSurvey.js`)

- `dismissed`만 종료로 본다. 지금 값 `answered`는 "서버에 물어 볼 것"으로 바꾼다.
- 답한 뒤에는 `answered:<회차>:<ISO 시각>`을 쓴다. 이 시각부터 56일 안이면 서버에 묻지 않는다(방문마다 조회가 늘어 nginx 분당 한도에 닿지 않게). 옛 값 `answered`와 깨진 값은 서버에 묻는다.
- 판정은 여전히 서버다. 브라우저 값은 조회를 줄이는 용도만이다.

### 6-2. 조회와 제출 (`useSurvey.js`)

- 상태에서 `round`를 받아 들고, 응답·닫기·추가 문항 요청 본문에 `round`를 넣는다(`submission`).
- `resting`, `answered`, `dismissed`면 재시도하지 않는다. `awaitingPageView`는 지금 정의(`available` + `!eligible`) 그대로.
- 409 `answered`를 받으면 지금처럼 끝으로 처리하고 숨긴다.
- `survey_interaction`/`survey_impression` props에 `round`를 더한다(집계에서 회차별로 가르게).

### 6-3. 이어지는 이유 문항 (`SurveyCard.jsx`)

- 첫 문항을 인라인에서 답하면 감사 문구 자리에 이유 문항 하나를 바로 보인다. 버튼을 한 번 더 누르게 하지 않는다.
- 문항 하나: 선택에 따라 고른다(제안). `very_disappointed`, `somewhat_disappointed` → `benefit`. `not_disappointed`, `no_longer_using` → `missing`. 선택지와 서버 검증 목록은 바꾸지 않는다(미해결 2).
- `건너뛰기`를 누르면 `survey_interaction` `action=followup_skipped`를 쏘고 감사 문구로 끝낸다. 서버 요청은 없다.
- 고르면 `/follow-up`으로 그 한 키만 보낸다(서버가 이미 한 키만 와도 받는다). `기타`는 지금 입력란과 200자 규칙.
- 도크(모달)로 답한 경우도 같은 한 문항을 모달 다음 단계로 바로 잇는다. 두 문항 모달 흐름은 걷어낸다.
- 360px에서 문항, 선택지, 건너뛰기가 화면 밖으로 나가지 않는다.

### 6-4. 닫기

문구와 흐름은 그대로다. 닫기는 영구라 약속이 지켜진다.

## 7. 고려한 접근

| 접근 | 장점 | 한계 |
| --- | --- | --- |
| 회차마다 새 설문 ID(`pmf-2027-01` 등) | 서버 변경 적음 | 닫은 사람 기억이 ID마다 풀려 "다시 표시되지 않습니다"가 거짓이 된다. 시기별 비교가 ID 이름에 묶인다 |
| 같은 ID + `round` 속성 (선택) | 닫기 약속 유지, 쌓인 줄이 1회차로 그대로 읽힘 | 판정 코드가 길어진다 |
| 안내 상한을 브라우저 `localStorage`로 | 서버 변경 없음 | 서버가 판정한다는 원칙(컨트롤러 주석)과 어긋나고 저장소 삭제로 풀린다 |
| 간격, 상한을 `survey-settings.json` 칸으로 | 운영에서 조정 | 10번 묶음(설정 파일, 응답 계약, 콘솔 카드)이 통째로 따라온다. 이번에 필요 없다 |

## 8. 구현 순서

1. **API 구현자** (`api/`)
   1. `PmfSurveyService` 상태 분리, 회차, 다시 묻기, 안내 상한, `resting`, 시각 `+09:00`.
   2. `SurveyController` `Submission.round`, 조회 응답에 `round`.
   3. `SurveyEligibility` 한국 날짜.
   4. 시험(9절). 병합, 배포. 옛 웹은 `localStorage`의 `answered`로 서버에 안 묻고, 새 응답엔 `round`가 없어 서버가 기대 회차로 받는다 — 동작이 그대로다.
2. **스크립트** `scripts/experiments.py` 135, 177행: `ts`를 파싱해 한국 날짜로. 역할표에 스크립트 담당이 없어 API 구현자 PR에 함께 넣는다(미해결 4).
3. **웹 구현자** (`web/`) 6절. 프리뷰, 360px 스크린샷, 사용자 승인 뒤 병합.

## 9. 시험 (끝 조건을 박는 것)

API (`PmfSurveyServiceTest`, `PmfSurveyControllerTest`):

- 1회차 응답 뒤 55일 23시간: 핵심 행동과 새 세션이 있어도 `eligible=false`, `state=answered`.
- 56일 지남 + 최근 행동 + 다른 세션: `eligible=true`, `round=2`. 응답 줄에 `round="2"`.
- `round` 없는 옛 `survey_answer` 줄 하나가 있는 원장: 1회차로 읽혀 위 두 시험이 같게 나온다.
- 닫은 사람: 몇 주가 지나도 `eligible=false`, `state=dismissed`. 2회차에 닫아도 같다.
- 같은 회차 두 번: 두 번째는 409 `answered`, 원장의 해당 회차 줄 수 1. 낡은 `round=1`로 2회차 자리에 내면 409.
- 상한: 서로 다른 세션 3개에 `assigned` 뒤 4번째 세션은 `eligible=false`, `state=resting`. 3번째 세션 새로고침은 `eligible=true`. `t3+14일` 뒤 새 세션은 다시 `eligible=true`.
- 상한 셈은 응답 뒤 0부터: 1회차 전 `assigned` 3번은 2회차 셈에 안 든다.
- `Z` 줄과 `+09:00` 줄이 섞인 원장에서 14일 경계와 56일 경계가 같다.
- 새 줄의 `ts`가 `+09:00`으로 끝난다.
- 조회 응답 키 집합이 `surveyId, enabled, eligible, state, round`.
- `SurveyEligibilityTest`: `2026-12-23T16:30:00Z` 줄이 `2026-12-24` 접속일로 든다.

웹 (`pmfSurvey.test.js`):

- `terminalState`: `dismissed`만 종료. `answered`(옛 값)는 조회. `answered:1:<56일 안>`은 조회 안 함, 56일 지나면 조회.
- `submission`에 `round`가 실린다.
- `resting`은 재시도 대상이 아니다.
- 이유 문항 고르기: 선택별 문항 키, 건너뛰기는 서버 요청 없음.

스크립트: 한국 날짜 변환 시험(`Z`, `+09:00`, 빈 값).

## 10. 미해결 (개발자 결정)

1. 새 문구: 건너뛰기 버튼 글자, 인라인 이유 문항 제목을 기존 제목(`가장 도움이 되는 점이 무엇인가요?`, `가장 아쉬운 점이 무엇인가요?`)대로 쓸지.
2. 이유 문항을 선택별로 하나 고르는 제안(6-3)이 맞는지, 아니면 모두에게 한 문항(예: `missing`)인지. 선택별로 가르면 `benefit`과 `missing`의 응답자 모집단이 갈린다.
3. 운영 서버 JVM 시간대가 KST인지. `EventController`의 `OffsetDateTime.now()` 줄이 `+09:00`인지 운영 원장 한 줄로 확인이 필요하다. 이번 설계는 PMF 서버 줄만 고친다.
4. `scripts/experiments.py` 수정을 API 구현자 PR에 넣는 것이 괜찮은지.

## 변경 이력

- 2026-12-24: 옛 값 `answered`인 응답자(53명)는 방문마다 서버를 조회하는 증가를 받아들인다. 조회 응답에 마지막 응답 시각을 담아 브라우저 값을 다시 쓰는 방법은 쓰지 않는다. 코드는 바꾸지 않는다(PR 댓글 지적 4 판단).
- 2026-12-24: 설문 자리를 목록 사이 하나로 줄이고 문구와 버튼을 바꾼다(사용자 결정). 방문자 배정별 수치(11-08~12-24): 하단 안내(눌러야 문항이 열림) 배정 153명, 문항을 본 사람 1명, 응답 0명. 목록 사이 인라인(문항이 바로 보임) 배정 542명, 문항을 본 사람 463명, 응답 52명. 그래서 하단 안내, `surveyArm` 배정, 모달 두 단계와 그 시험을 지운다. 하단 고정 카드로 바꾸는 안도 만들어 봤으나 쓰지 않는다. 몇 번째 카드 앞에 놓을지(`inlineSurveyBeforeCard`)는 그대로 둔다. 6절의 모달 2단계 설명은 이 항목이 대체한다.
- 2026-12-24: 설문 카드의 높이를 재서 정하던 코드를 지운다. 홈 껍데기의 `.v2 *`가 `box-sizing`을 덮어 아래 38px(마지막 보기, 감사 문구)이 잘렸다. 카드는 내용만큼 늘어난다.
- 2026-12-24: 첫 문항은 `이 서비스가 없어진다면 어떨 것 같으세요?`, 보기는 `많이 아쉬워요`, `조금 아쉬워요`, `괜찮아요`, `이제 잘 안 써요`다. 저장값은 그대로다. 묻는 말이 달라졌으므로 배포 전 응답 53건과 뒤의 응답은 날짜로 갈라 본다.
- 2026-12-24: 인라인 `기타` 뒤 버튼은 새 문구 대신 모달과 같은 `제출하기`를 쓴다. 모달 2단계 건너뛰기와 인라인 이유 문항 ×도 `followup_skipped`를 남긴다(응답이 저장된 뒤에는 남기지 않는다).
