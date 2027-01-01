# 624. 검색 기록 시험의 우연한 실패를 없애고 푸시 구독 주소를 HTTP로 시험한다

이슈: [#624](https://github.com/woowacourse-teams/2026-to-discount/issues/624). 분야 `api`, 시험만 바꾼다. 운영 코드는 건드리지 않는다.

## 1. 문제

### 1-1. 검색 기록 시험이 가끔 깨진다

`api/src/test/java/com/discounttracker/analytics/EventControllerTest.java`의
`acceptsBrandSearchSubmittedWithMaskedQuery`는 마지막 단언이 기록 한 줄 전체를 본다.

```java
assertFalse(loggedEvent.contains("1234"));
```

그 줄에는 요청마다 달라지는 값(시각, 해시 같은 것)이 함께 적힌다. 그 값에 `1234`가 우연히 끼면
가리기가 맞게 돌아도 시험이 깨진다. 배포가 시험을 다시 돌리므로 배포도 멈춘다.

지키려는 것은 "검색어(`query`)에 긴 숫자열이 남지 않는다"이다. 줄 전체는 그 성질과 관계가 없다.

### 1-2. 푸시 구독 주소는 JSON 모양을 시험하지 않는다

`api/.../web/PushSubscriptionController.java`의 `POST /api/push/subscriptions`와
`DELETE /api/push/subscriptions`는 `PushStateWriteEntryPointTest`에서 컨트롤러 메서드를 직접 부르는
시험만 있다. 요청 레코드를 자바로 만들어 넘기므로, 웹이 보내는 JSON 필드 이름과 레코드 필드 이름이
어긋나도 시험은 초록이다.

웹이 보내는 몸(`web/src/pushNotifications.js`):

- 등록: `subscriptionBody`가 `{ endpoint, keys: { p256dh, auth }, visitorId, analyticsEnabled }`를 만든다.
  `keys`는 브라우저 `PushSubscription.toJSON()`의 값 그대로다.
- 해지: `{ endpoint }`.

어긋났을 때 서버가 하는 일(현재 코드로 읽은 것):

| 어긋난 필드 | 서버 결과 | 지금 시험이 잡나 |
| --- | --- | --- |
| `endpoint` | `null` → `PushEndpointPolicy` 거절 → 400 | 아니오 |
| `keys`, `p256dh`, `auth` | `keys == null` → 400, 또는 저장소가 `IllegalArgumentException` → 400 | 아니오 |
| `visitorId` | `null`로 **조용히** 저장, 200 | 아니오 |
| `analyticsEnabled` | `false`로 **조용히** 저장, 200 | 아니오 |
| 해지 `endpoint` | 400 | 아니오 |

뒤의 두 줄은 상태 코드만 봐서는 못 잡는다. 저장된 값을 꺼내 봐야 한다(AGENTS.md 1: 값을 조용히 잃는다).

## 2. 변경

### 2-1. 검색 기록 시험은 `query` 값만 본다

`acceptsBrandSearchSubmittedWithMaskedQuery`에서:

- 고른 줄을 `tools.jackson.databind.ObjectMapper`로 읽는다(같은 파일의 첫 시험이 이미 그렇게 한다).
- `row.path("props").path("query").asString()`을 꺼낸다.
- 단언:
  - `assertEquals("뿌링클 #", query)` — 문자열 포함 검사 `"query":"뿌링클 #"`를 대신한다.
  - `assertFalse(query.contains("1234"))`, `assertFalse(query.matches(".*\\d{4,}.*"))` 중 하나 이상.
    `assertEquals`로 이미 충분하지만, 의도(숫자열이 가려졌다)를 이름으로 남기려고 둔다.
- 줄 전체에 대한 `contains("1234")`는 지운다.
- `unexpected` 키가 빠졌는지는 줄 전체 문자열 대신 `row.path("props").has("unexpected")`로 본다.
  같은 이유(다른 값에 우연히 그 글자가 들어갈 수 있다)로 구조로 짚는다. 나머지 `contains` 단언은
  키와 값을 함께 보는 `"key":"value"` 꼴이라 우연히 맞을 일이 없어 그대로 둔다.

끝 조건 증명:

- 통과 쪽: 다른 값에 `1234`가 있어도 통과하는지. 요청 `props`에 허용된 다른 칸(예: `results`)이나
  최상위 `sessionId`에 `1234`를 넣은 두 번째 시험을 하나 더한다. 그 칸이 기록에 실제로 남는다는
  양성 단언(`contains("1234")`가 그 칸 값에서 참)을 먼저 둔 뒤, `query` 단언이 통과함을 본다.
  남지 않는 칸에 넣으면 시험이 아무것도 증명하지 못하므로, 기록에 남는 칸을 구현자가 코드로 확인해 고른다.
- 깨지는 쪽: `query`에 숫자열이 남으면 `assertEquals("뿌링클 #", ...)`이 깬다. 구현 중 가리기
  호출을 잠시 빼고 시험이 빨개지는지 한 번 확인하고, 결과를 PR 확인 절에 적는다(커밋하지 않는다).

### 2-2. 푸시 구독 HTTP 시험을 더한다

새 파일 `api/src/test/java/com/discounttracker/web/PushSubscriptionHttpTest.java`.

준비:

- MockMvc로 실제 HTTP 경로와 Spring의 JSON 변환기를 거친다. 컨트롤러 메서드를 직접 부르지 않는다.
- 푸시가 켜진 상태여야 한다: `discount.push.enabled=true`, `public-key`, `private-key`에 가짜 값,
  `state-path`는 `@TempDir` 아래 파일(`@DynamicPropertySource`로 넣는다).
- **발송 스케줄러를 막는다.** `NewOfferNotificationService.sendDueOffer`가 `@Scheduled(fixedDelay = 1000)`라
  전체 컨텍스트를 띄우면 등록한 가짜 구독으로 보내기를 시도할 수 있다. 둘 중 하나:
  - `@WebMvcTest(PushSubscriptionController.class)` + `@Import`로 `PushProperties`, `PushStateStore`,
    `ClientFingerprint`만 올린다(스케줄러가 없다). `PushStateStore`가 요구하는 `Clock` 빈이 없으면 시험 설정에서 준다.
  - 또는 `@SpringBootTest`에 `@MockitoBean NewOfferNotificationService`.
  앞의 것을 권한다. 어느 쪽이든 Boot가 쓰는 것과 같은 JSON 설정을 거치는지가 요건이다
  (`standaloneSetup`은 기본 변환기를 써서 Boot 설정과 다를 수 있어 쓰지 않는다).
- 요청 몸은 웹 `subscriptionBody`가 만드는 모양을 문자열 JSON으로 그대로 적는다. 주석에
  `web/src/pushNotifications.js`의 `subscriptionBody`와 해지 몸을 출처로 남긴다.
  `endpoint`는 `PushEndpointPolicy`가 허용하는 주소(`https://fcm.googleapis.com/...`)를 쓴다.

시험:

1. **등록이 모든 필드를 저장한다.** 웹 모양 그대로 POST → 200, `$.subscriptionId` 있음.
   이어 `PushStateStore.activeSubscriptions()`에서 그 구독을 찾아
   `endpoint`, `p256dh`, `auth`, `visitorId`, `analyticsEnabled == true`를 모두 단언한다.
   `analyticsEnabled`는 기본값 `false`와 구별되도록 반드시 `true`로 보낸다.
   `visitorId`도 `null`이 아닌 값으로 보낸다. 이 두 단언이 표의 "조용히" 두 줄을 막는다.
2. **해지가 구독을 내린다.** 1번 뒤 `{ "endpoint": ... }`로 DELETE → 204, `activeSubscriptions()`에 그 endpoint가 없다.
   양성 신호: 해지 전에 있었음을 같은 시험 안에서 먼저 단언한다.
3. **잘못된 요청 하나.** `keys` 없이 POST → 400, `$.error == "invalid_subscription"`, 저장된 구독 수가 늘지 않는다.

끝 조건 증명: 구현 중 요청 레코드 필드 이름(예: `visitorId` → `visitor`, `endpoint` → `url`)을 잠시 바꿔
1번이나 2번이 빨개지는지 확인하고 PR 확인 절에 적는다(커밋하지 않는다).

## 3. 묶음 점검 (`docs/CHANGE-PROPAGATION.md`)

- 7절 행동 이벤트: 받는 쪽 `EventController`를 건드리지 않고 이벤트 목록도 바꾸지 않는다. 대조 스크립트 영향 없음.
- 5절 알림: 보내는 쪽과 `data/push-state.json` 형식을 바꾸지 않는다. 시험은 임시 파일만 쓴다.
- 푸시 구독 JSON은 묶음 표에 따로 없다. 웹 `subscriptionBody`와 서버 요청 레코드가 한 쌍인데
  서로 맞대는 장치가 없다. 이번 시험이 서버 쪽에서 웹 모양을 고정하지만, 웹이 먼저 바꾸면 서버 시험은 모른다.
  묶음 표에 이 쌍을 더하는 것은 이번 범위 밖으로 두고 후속으로 남긴다(아래 5절).

## 4. 하지 않는 것

- 운영 코드(`EventController`, 가리기 로직, `PushSubscriptionController`) 수정.
- 같은 꼴의 다른 시험(`SurveyControllerTest`의 `all.contains("010-1234-5678")` 등) 손보기.
  그쪽은 긴 숫자열 전체를 찾아 우연히 맞을 확률이 훨씬 낮다. 이번에는 이슈가 짚은 시험만 고친다.
- 웹 시험 변경.

## 5. 후속

- 푸시 구독 몸 대조: 웹 `subscriptionBody`의 필드 목록과 서버 `SubscriptionRequest` 필드를 맞대는
  검사(또는 `CHANGE-PROPAGATION.md`에 묶음 한 줄)를 더할지 정한다. 끝 조건: 한쪽 이름만 바꾸면 검사가 깨진다.

## 6. 확인 명령

- `cd api && ./gradlew test --tests '*EventControllerTest' --tests '*PushSubscriptionHttpTest' --tests '*PushStateWriteEntryPointTest'`
- 전체: `docs/WORKFLOW.md` §5의 api 확인 명령.
