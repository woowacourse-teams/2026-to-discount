# 555. PMF 설문 회차, 다시 묻기, 안내 상한 (서버 몫)

상태: 구현 전 설계 검토

기준일: 2026-12-24 · 이슈 #555 · 정본 설계 [544-pmf-survey-rounds.md](https://github.com/woowacourse-teams/2026-to-discount/blob/feat/544-pmf-survey-rounds/docs/design/544-pmf-survey-rounds.md) · 웹 몫 PR #554

## 1. 결론

- 승인된 544 설계의 5절, 8절 1~2번, 9절 API·스크립트 시험을 그대로 구현한다. 아래 2~4절은 옮겨 적은 것이고, 새로 정한 것은 5절 "544와 다르게 하는 것" 하나뿐이다.
- 새로 정한 것: `SurveyEligibility` 스냅샷 버전을 1에서 2로 올린다. 날짜 계산 방식이 바뀌어 옛 스냅샷의 접속일(UTC 날짜)과 새 줄의 날짜(한국 날짜)가 섞이지 않게 하기 위함이다.
- 계약(5-5, 5-6)은 PR #554 웹이 이미 따르고 있다. 키 이름과 값을 바꾸지 않는다.
- 배포 순서: 이 PR이 먼저 병합·배포되고, 그다음 PR #554를 병합한다. `round`를 안 보내는 지금 웹도 전과 같이 저장된다.

## 2. 서버 설계 (544 5절 옮김)

### 2-1. 상수

```java
static final Duration REASK_AFTER = Duration.ofDays(56);   // 8주
static final int IMPRESSION_CAP = 3;                        // 상한
static final Duration REST = Duration.ofDays(14);           // 쉬는 기간
```

설정 파일로 빼지 않는다(544 7절: 10번 묶음이 통째로 따라온다).

### 2-2. `User` 상태 바꿈 (`PmfSurveyService`)

`terminal` 하나를 다음으로 나눈다.

- `boolean dismissed`
- `int answeredRounds`: 본 회차 중 가장 큰 값(없으면 0)
- `Instant lastAnsweredAt`: 마지막 `survey_answer` 시각
- `List<Shown> shown`: 마지막 응답 뒤 안내가 보인 세션과 시각(2-4)

`followUpSession`, `choice`, `followUpSaved`는 마지막 회차 기준으로 그대로 둔다. 새 `survey_answer`를 읽을 때 `followUpSaved=false`로 되돌리는 지금 코드가 회차마다 맞는 동작이다.

원장 의미(544 4절):

- `props.round`가 없는 `survey_answer`, `survey_closed`, `survey_followup_answer`는 1회차다. 쌓인 줄을 다시 쓰지 않는다.
- 새 줄에는 `props.round`를 문자열(`"1"`, `"2"`, …)로 넣는다.
- `survey_closed`가 한 번이라도 있으면 어느 회차에서 닫았든 그 방문자는 끝이다.
- `props.round`가 숫자로 안 읽히면(깨진 값) 1회차로 본다. 값을 조용히 잃지 않게 시험으로 박는다.

### 2-3. 판정 `qualifies`

순서대로, 하나라도 아니면 `false`.

1. 지금 조건(유효 ID, 개발 트래픽 제외, 세션 시작 시각, 최근 14일 핵심 행동이 이 세션보다 앞선 다른 세션에 있음).
2. `dismissed`가 아님.
3. `answeredRounds == 0` 이거나 `now - lastAnsweredAt >= REASK_AFTER`.
4. 회차 2 이상이면 핵심 행동이 `lastAnsweredAt` 뒤에 있어야 한다.
5. 안내 쉼이 아님(2-4).

### 2-4. 안내 횟수

- "보인 한 번" = 원장의 `survey_interaction` 중 `props.surveyId == ID`, `props.action == "assigned"`인 줄의 서로 다른 `sessionId` 하나. 문구가 아니라 구조 신호다.
- 세는 범위: `lastAnsweredAt`(없으면 처음) 뒤의 줄만.
- 쉼: 세는 범위 안에서 시간순 3번째 세션의 시각을 `t3`라 하면 `now < t3 + REST` 동안 `eligible=false`. 14일이 지나면 그 뒤부터 다시 0으로 센다(묶음 단위).
- 지금 세션이 이미 센 세션 중 하나면 쉬지 않는다(3번째 세션 새로고침에서 계속 보인다).
- `shown`은 마지막 응답 뒤만 들고, 응답을 읽으면 비운다.

### 2-5. 응답 접수 `save` (계약 고정)

- `SurveyController.Submission`에 선택 칸 `Integer round`를 더한다.
- 잠금 안에서 `expected = answeredRounds + 1`.
  - 응답: `dismissed`면 `"dismissed"`(409). `qualifies`가 아니고 `answeredRounds>0`이면 `"answered"`(409), 그 밖은 `"not_eligible"`(409). `round`가 왔는데 `expected`와 다르면 `"answered"`(409). `round`가 없으면 `expected`로 본다(옛 웹 호환).
  - 닫기: `dismissed`면 `"dismissed"`. 대상일 때만 받는다. 줄에 `round=expected`.
  - 추가 문항: 지금 검사에 더해 `round`가 왔으면 `answeredRounds`와 같아야 한다. 줄에 `round=answeredRounds`.
- POST 응답 모양은 그대로 `{"ok", "state"}`.

### 2-6. 조회 응답 (계약 고정)

`GET /api/survey?surveyId=pmf-2026-11&visitorId=…&sessionId=…`

```json
{"surveyId": "pmf-2026-11", "enabled": true, "eligible": true, "state": "available", "round": 2}
```

- `state`: `"closed"` | `"dismissed"` | `"answered"`(답했고 다음 회차 전) | `"resting"`(상한으로 쉼) | `"available"`.
  - `available` + `eligible=false`는 지금처럼 "page_view 도착 대기"만 뜻한다. 쉼은 반드시 `resting`으로 낸다.
  - 8주가 지나 다시 물을 차례인 응답자는 `available`.
- `round`: `eligible`이면 `answeredRounds+1`, 아니면 `answeredRounds`(0 가능). 정수.
- 설문이 꺼진 경우(`closed`)에도 `round` 키를 넣는다(값 0). 키 집합이 상태마다 같아야 웹이 칸 부재와 0을 헷갈리지 않는다. 544 5-6의 "키 집합 고정"을 상태 전부로 읽은 것이다.
- `SurveyController` 46행의 `Map.of`에 `round`를 더한다. 쿠폰 설문 응답 모양은 건드리지 않는다.

### 2-7. 시각

- `VisitEvent.server`에 넘기는 `ts`를 `OffsetDateTime.ofInstant(clock.instant(), ZoneId.of("Asia/Seoul")).toString()`으로 바꾼다(`PmfSurveyService` 127행, `PmfSurveyDemoController` 23~24행).
- 읽는 쪽 `Instant.parse`(191행)는 오프셋 값도 받는다. `Z` 줄과 `+09:00` 줄이 섞인 원장에서 판정이 같아야 한다.
- `SurveyEligibility` 287행: `ts.substring(0,10)` 대신 `OffsetDateTime.parse(ts)`를 `Asia/Seoul` 날짜로 바꾼다. 파싱 실패(`DateTimeParseException`)는 그 줄의 날짜만 건너뛴다. Jackson 오류가 아니므로 ADR-012의 Jackson 예외 규칙과 섞지 않는다.

## 3. 스크립트 (544 8절 2번 옮김)

- `scripts/experiments.py` 135행(`until` 절단), 177행(`day`)의 `ts[:10]`을 "파싱 뒤 한국 날짜"로 바꾼다. 작은 함수 하나(`kst_day(ts)`)로 두고 두 자리가 함께 쓴다.
- 빈 값, 파싱 실패는 지금처럼 빈 문자열을 돌려준다(135행 비교와 177행 동작 유지).
- PR #551이 같은 파일의 `top`을 고친다. 이 PR은 위 두 줄과 새 함수만 고치고 `top` 근처는 건드리지 않는다. 충돌이 나면 나중에 병합되는 쪽이 맞춘다.
- 544 미해결 4(스크립트를 API PR에 넣기)는 이슈 #555 할 일 4번으로 정해졌다.

## 4. 시험 (544 9절 API·스크립트 옮김)

`PmfSurveyServiceTest`, `PmfSurveyControllerTest`:

- 1회차 응답 뒤 55일 23시간: 핵심 행동과 새 세션이 있어도 `eligible=false`, `state=answered`.
- 56일 지남 + 최근 행동 + 다른 세션: `eligible=true`, `round=2`. 응답 줄에 `round="2"`.
- `round` 없는 옛 `survey_answer` 줄이 있는 원장: 1회차로 읽혀 위 두 시험이 같게 나온다.
- 닫은 사람: 몇 주가 지나도 `eligible=false`, `state=dismissed`. 2회차에 닫아도 같다.
- 같은 회차 두 번: 두 번째는 409 `answered`, 원장의 해당 회차 줄 수 1. 낡은 `round=1`로 2회차 자리에 내면 409.
- `round` 없이 응답, 닫기, 추가 문항을 보내면 전과 같이 저장되고 줄에 기대 회차가 붙는다(이슈 끝 조건).
- 상한: 서로 다른 세션 3개에 `assigned` 뒤 4번째 세션은 `eligible=false`, `state=resting`. 3번째 세션 새로고침은 `eligible=true`. `t3+14일` 뒤 새 세션은 다시 `eligible=true`.
- 상한 셈은 응답 뒤 0부터: 1회차 전 `assigned` 3번은 2회차 셈에 안 든다.
- `Z` 줄과 `+09:00` 줄이 섞인 원장에서 14일 경계와 56일 경계가 같다.
- 새 줄의 `ts`가 `+09:00`으로 끝난다.
- 조회 응답 키 집합이 `surveyId, enabled, eligible, state, round`(꺼진 설문 포함).

`SurveyEligibilityTest`:

- `2026-12-23T16:30:00Z` 줄이 `2026-12-24` 접속일로 든다.
- 버전 1 스냅샷 파일이 있으면 버리고 원장 처음부터 읽는다(5절).

스크립트: 한국 날짜 변환 시험(`Z`, `+09:00`, 빈 값, 깨진 값).

## 5. 544와 다르게 하는 것

| 무엇 | 544 | 이번 | 이유 |
| --- | --- | --- | --- |
| `SurveyEligibility` 스냅샷 | 언급 없음 | `new EventLogSnapshot(eventLog.path(), "survey", 1)`(64행)의 버전을 2로 올린다 | 스냅샷은 `days`를 날짜 문자열 집합으로 저장하고, 이어 읽은 줄만 새 방식으로 센다. 버전을 그대로 두면 옛 줄은 UTC 날짜, 새 줄은 한국 날짜로 섞여 같은 방문자의 접속일이 하루 더 늘 수 있다. 버전이 다르면 처음부터 다시 읽는다는 동작은 구현자가 `EventLogSnapshot`에서 확인하고 시험으로 박는다 |
| 조회 응답 `round` | 대상 상태에 정수 | `closed`에도 0으로 넣는다 | 키 집합 고정을 상태 전부로 적용 |
| 깨진 `props.round` | 언급 없음 | 1회차로 읽는다 | 옛 줄과 같은 취급. 줄을 버리면 응답자가 다시 대상이 된다 |

## 6. 변경 전파

`docs/CHANGE-PROPAGATION.md` 기준(544 3절에서 서버 몫만):

- **8. 저장소 경계와 배포 순서**: 이 PR 배포 뒤 PR #554 병합. 웹 몫은 이번에 넣지 않는다. PR #554가 이미 맡고 있다.
- **7. 행동 이벤트**: 서버는 새 이벤트 이름을 만들지 않는다. `assigned`를 읽기만 한다. `followup_skipped`는 웹 몫.
- **10. 설문 설정**: 쿠폰 설문 설정은 건드리지 않는다. `SurveyEligibility`는 날짜 계산과 스냅샷 버전만 바꾼다.
- **9. 새 파일**: 새 테스트 파일을 만들면 `docs/PROJECT-STRUCTURE.md`를 재생성한다.

## 7. 구현 순서

1. API 구현자: 2절(`PmfSurveyService`, `SurveyController`, `PmfSurveyDemoController`, `SurveyEligibility`), 4절 API 시험.
2. 같은 PR에 3절 스크립트와 스크립트 시험.
3. 병합, 배포, 운영 `GET /api/survey` 응답에 `round` 키가 보이는지 확인해 PR에 기록. 그 뒤 PR #554.

## 8. 미해결

- 544 미해결 3(운영 JVM 시간대)은 이번 범위 밖이다. 이번 변경은 시간대를 `Asia/Seoul`로 명시해 JVM 시간대와 무관하다.

## 9. 변경 이력

- 2026-12-24 구현 중 정한 세부(권한자 댓글은 `/approve-design`뿐이라 설계 변경 없음):
  - 새 줄 `ts`는 `OffsetDateTime.toString()` 대신 `withNano(0).format(ISO_OFFSET_DATE_TIME)`으로 쓴다(`SurveySettings`와 같은 방식). `toString()`은 초가 0이면 초를 생략해 `2026-11-04T15:00+09:00`이 되는데, 초 없는 값은 `Instant.parse`와 파이썬 쪽 읽기에 불안하다. 결과는 늘 `…:00+09:00` 꼴이다.
  - 읽는 쪽 `Instant.parse`는 `OffsetDateTime.parse(...).toInstant()`로 바꿨다(오프셋과 `Z`를 모두 받는다).
  - 추가 문항의 `round`가 `answeredRounds`와 다르면 `not_eligible`(409)로 돌려준다(2-5는 코드를 정하지 않았다).
  - 닫기도 응답과 같은 거절 코드를 쓴다: `dismissed`, 낡은 `round`는 `answered`, 대상이 아니면 응답한 적 있으면 `answered`, 없으면 `not_eligible`.
