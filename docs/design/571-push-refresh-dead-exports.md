# 571. 푸시 구독 갱신 경로 확정과 부르는 곳 없는 웹 export 삭제

이슈: https://github.com/woowacourse-teams/2026-to-discount/issues/571 (출처 PR #563)
분야: web. api는 바꾸지 않는다.

## 1부. 푸시 구독 갱신

### 관측 (2026-12-24, 코드 읽기)

이슈는 "연결하기로 정한다"였다. 그런데 앱 시작 때 기존 구독을 서버에 다시 저장하는 경로는 **이미 제품 코드에 있다.**

- `web/src/App.jsx:551`이 `<PushNotificationSetting>`을 조건 없이 그린다.
- `web/src/PushNotificationSetting.jsx:169-203`의 effect가 `availability === 'ready'`일 때 `currentSubscription()`을 부르고, 구독이 있으면(`initialize: true`일 때만) `syncPushSubscription({ subscription, visitorId, analyticsEnabled: !optedOut() })`을 재시도 래퍼(`createPushSyncRetry`)로 보낸다.
- 구독이 없으면 아무것도 보내지 않는다. 즉 "이미 구독한 사람만 부른다"는 조건을 이 경로가 이미 지킨다.
- `refreshExistingSubscription`(`web/src/pushNotifications.js:85`)은 같은 일(`currentSubscription` → `saveSubscription`)을 재시도 없이 하는 사본이다.

설계에서 확인하라던 두 가지:

- **알림 설정을 덮는가:** 서버 구독 레코드(`api/.../push/PushSubscription.java`)의 필드는 endpoint, 키, visitorId, analyticsEnabled, 시각, active뿐이다. 사용자가 고르는 알림 설정 필드가 없으니 다시 저장해도 덮을 설정이 없다. analyticsEnabled는 매번 현재 동의(`!optedOut()`)로 보내는 것이 의도다.
- **구독한 사람만 부르는가:** 위 effect가 `if (!subscription) return`으로 지킨다.

### 결정

`refreshExistingSubscription`을 **연결하지 않고 지운다.** 연결하면 앱 시작마다 같은 POST가 두 번 나가고, 하나는 재시도와 실패 표시(`setFailed`)를 거치지 않는다. 이슈가 원한 결과(브라우저가 주소를 바꿔도 다음 방문에 서버가 새 주소를 받음)는 기존 경로가 이미 낸다. 이슈 끝 조건의 "함수와 시험이 함께 삭제됨" 쪽을 택한다.

대신 기존 경로가 그 일을 한다는 것을 테스트로 박는다. 지금은 `syncPushSubscription` 단위 테스트만 있고, "마운트하면 기존 구독을 저장한다"를 지키는 시험이 없다. 그래서 이번에 함수를 지우면 이 결론을 막는 것이 없다.

### 할 일

1. `pushNotifications.js`에서 `refreshExistingSubscription` 삭제. `pushNotifications.test.js`의 import와 그 시험(129행 부근) 삭제.
2. 시험 추가(`PushNotificationSetting`의 시작 경로). 방식은 구현자가 고르되 기존 `ChartBoundary.test.js`처럼 esbuild로 묶어 부르는 방식이 이미 있다. 박을 것:
   - 기존 구독이 있으면 마운트 뒤 `POST /api/push/subscriptions`가 한 번, 본문에 그 구독의 endpoint와 현재 visitorId, analyticsEnabled가 실린다(양성 신호).
   - 기존 구독이 없으면 POST가 0번. 단 이 0이 관측이 되려면 같은 시험에서 `getSubscription`이 실제로 불렸음을 함께 단언한다.
   - 컴포넌트를 묶어 렌더하는 비용이 지나치면, effect 안의 시작 동기화 부분을 순수 함수로 빼서 그 함수를 시험해도 된다. 이때 컴포넌트가 그 함수를 부르는지는 import 단언으로 확인한다.
3. 커밋 1: `[WEB] refactor: 푸시 구독 갱신 사본을 지우고 앱 시작 저장을 시험으로 박음`.

## 2부. 부르는 곳 없는 export

재검색(2026-12-24, `web/` 전체, node_modules 제외). 표의 이름은 정의한 파일과 시험 말고 나오는 곳이 없다. 같은 파일 안에서 쓰는 곳도 없다(정의 줄만 나옴).

| export | 파일 | 결정 | 함께 고칠 시험 |
|---|---|---|---|
| `bundleFirst` | `filters.js:217` | 삭제 | 없음 |
| `PRIMARY` | `surveyQuestions.js:89` | 삭제 | 없음. `SECTIONS`의 `primary` 필드는 다른 곳이 읽는지 구현자가 확인하고, 안 읽으면 그대로 둔다(데이터라 이번 범위 밖) |
| `fetchSurveyStatus` | `api.js:30` | 삭제 | `auditCharacterization.test.js:168-171`에서 `fetchSurveyStatus` 단언만 뺀다. 같은 시험의 `fetchBrands` 단언은 남긴다 |
| `indexToSlot` | `bannerScroll.js:25` | 삭제 | `bannerScroll.test.js:16-18` 단언 삭제. 30행은 다른 시험이 기대값을 만드는 데 쓰므로 계산된 숫자(`count`=3이면 3)로 바꾼다 |
| `recordPromptVisit`, `declinePrompt` | `pushPrompt.js:32,44` | 삭제 | `pushPrompt.test.js`의 두 함수 시험 삭제. 남는 `hasSeenOfferPrompt`, `recordOfferPromptSeen` 시험은 유지. 두 함수만 쓰던 저장소 키 상수가 있으면 같이 지운다 |
| `buildCards`, `polyPaths` | `shells/my-brands-v2/data.js:128,133` | 삭제 | `data.test.js`의 해당 시험(33, 43-44, 75행 부근)과 import 삭제. 두 함수만 쓰던 내부 도우미가 남으면 같이 지운다 |
| `resetPriceChartLoader` | `shells/my-brands-v2/loadPriceChart.js:22` | 유지 | 시험 사이 상태 초기화용(`loadPriceChart.test.js`, `ChartBoundary.test.js`가 `beforeEach`에서 부름). 이슈의 결정 |

- 지우기 직전에 구현자가 이름마다 `web/` 전체를 다시 찾는다. `web/api/`가 빌드 결과물에서 가져다 쓰는 경우(`shareApiBase`, `ssrJson` 선례)가 있어 `web/src`만 보면 안 된다.
- 커밋 2: `[WEB] refactor: 부르는 곳 없는 웹 export 8개 삭제`.

## 번지는 범위 (CHANGE-PROPAGATION)

- 푸시 묶음(143-144행)은 서버의 보내는 쪽과 상태 파일이다. 이번 변경은 웹의 저장 경로를 바꾸지 않고(요청 모양 그대로) 사본만 지우므로 서버 쪽은 넣지 않는다.
- 2부는 화면 동작을 바꾸지 않는다. 하지만 웹 변경이라 프리뷰 절차(WORKFLOW §3-3)는 따른다.

## 끝 조건

- 제품 코드와 시험에 `refreshExistingSubscription`이 없고, 시작 경로 저장 시험이 초록.
- 표의 삭제 8개가 코드와 시험에서 없음. `resetPriceChartLoader`는 남음.
- `web/`에서 `npm test`, `npm run build` 통과.
