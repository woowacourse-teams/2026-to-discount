# 547 자정을 넘긴 탭과 할인 기록 탭의 상태

이슈: https://github.com/woowacourse-teams/2026-to-discount/issues/547

## 결론

- 홈 목록: 탭이 다시 보일 때(`visibilitychange` → `visible`) 서울 날짜가 마지막으로 받은 날과 다르면 `fetchBrands()`를 조용히 한 번 부른다. 성공하면 바꾸고, 실패하면 지금 목록을 그대로 둔다. 로딩 화면, 오류 화면으로 넘어가지 않는다.
- 할인 기록 탭: `PriceChart`가 `loading`, `error`, `empty`, `ready` 네 상태를 구조로 가른다. 실패와 "기록 없음"을 가르려고 `fetchHistory`가 실패 때 `null` 대신 예외를 던진다.
- 웹만 바꾼다. API 응답 형태는 그대로다.

## 번지는 범위 (CHANGE-PROPAGATION)

- **6. 화면에 나가는 글자:** 받는 중, 실패, 다시 시도, 기록 부족 문구가 새로 들어간다. 세션이 정하지 않는다. 웹 구현자는 후보만 PR에 제안하고 프리뷰로 승인받는다.
- **7. 행동 이벤트:** 이번에 새 `track(...)`을 넣지 않는다. 넣고 싶으면 `ALLOWED_EVENTS`와 같이 가야 하므로 이번 범위 밖(이슈 댓글로 묻는다).
- 다른 묶음(확실성, 배너, 알림 등)은 닿지 않는다. 목록을 다시 받는 경로는 기존 `fetchBrands()`와 같아 서버 판정을 그대로 쓴다.

## 1. 날짜가 바뀐 탭의 목록 다시 받기 (`web/src/App.jsx`)

지금: `reloadKey === 0 && initial?.brands`면 받지 않고, 다시 보일 때 받는 곳이 없다. 만료는 API가 요청 때만 거르므로 어제 받은 목록이 끝난 할인을 계속 보인다.

설계:

- 서울 날짜 함수 하나를 공용으로 둔다: `seoulDate(now = new Date()) => now.toLocaleDateString('sv-SE', { timeZone: 'Asia/Seoul' })`. `PriceChart.windowDates`의 기본값도 같은 함수를 쓰게 한다(같은 판정이 두 곳에 갈라지지 않게). 위치는 recharts를 부르지 않는 파일(예: `web/src/seoulDate.js`).
- `loadedDay` ref: 목록을 마지막으로 성공해 받은 서울 날짜. SSR 목록(`initial.brands`)이면 SSR이 만든 날짜를 쓴다. SSR이 날짜를 넘기지 않으면 하이드레이션 시각의 서울 날짜로 둔다(**구현자가 SSR 쪽에 날짜가 있는지 확인**).
- 훅 `useDayRollover(onNewDay)`(새 파일 가능): `document.visibilitychange`에서 `visibilityState === 'visible'`이고 `seoulDate() !== loadedDay.current`면 `onNewDay()`. 동시에 한 번만 돈다(진행 중 플래그).
- `onNewDay`: `fetchBrands()` 성공 → `setBrands(v)`, `loadedDay` 갱신. 실패 → 아무것도 바꾸지 않고 `loadedDay`도 그대로(다음에 보일 때 다시 시도). `setBrands(null)`, `setError`를 부르지 않는다.
- 기존 `reloadKey` 경로(실패 화면 "다시 시도")가 성공할 때도 `loadedDay`를 갱신한다.
- 배너(`fetchBanners`)도 서버가 오늘 기준으로 거르므로 같은 시점에 같이 다시 받는다. 실패는 지금처럼 삼킨다.
- `pageNow.js`의 실시간 판정과 겹치지 않는지 구현자가 확인한다. 목록 데이터만 바꾸고 판정 시계는 건드리지 않는다.

시험(`App` 또는 훅 단위, vitest + fake timers):

1. 같은 날 다시 보임 → `fetchBrands` 0회.
2. 서울 날짜가 바뀐 뒤 다시 보임 → 정확히 1회, 성공 값으로 목록이 바뀜. 연달아 두 번 보임 이벤트가 와도 1회.
3. 날짜가 바뀌었고 받기 실패 → 이전 목록이 그대로이고 오류 화면 없음. 다음 보임 때 다시 1회.
4. UTC 날짜는 그대로인데 서울 날짜만 바뀐 시각(UTC 15:00 직후) → 1회. 경계를 서울 기준으로 본다는 양성 신호.

## 2. 할인 기록 탭의 세 상태 (`PriceChart.jsx`, `historyCache.js`, `api.js`)

지금: `data`가 `null`인 받는 중, `fetchHistory`가 `null`을 돌린 실패, 기록이 2점 미만인 경우가 모두 `rows.length === 0` → `null`(1달) 또는 기간 줄만으로 떨어진다. 묶음(`historyBundle`)에 브랜드가 없어도 `null`이라 실패와 구분이 안 된다.

설계:

- `fetchHistory`: 요청 실패, `!res.ok`, 파싱 오류는 예외를 던진다. 묶음에 브랜드가 없음은 **관측된 기록 없음**이므로 빈 결과(`{ best: [], byPlatform: {} }` 또는 지금 응답과 같은 빈 꼴)를 돌린다. 묶음 경로가 없는 서버는 지금처럼 브랜드별 요청으로 넘어간다.
- `prefetchHistory`: 거부된 프로미스는 캐시에서 지운다(지금 `null` 지우던 자리). 홈 카드의 미리 받기는 `.catch(() => {})`로 삼킨다.
- `PriceChart` 상태: `{ status: 'loading' | 'error' | 'ready', data }`. `brand`, `range`가 바뀌면 `loading`부터. 거부 → `error`. 성공 → `ready`.
- 렌더:
  - `loading`: 차트와 같은 높이의 자리(`.v2-hist__chart`)에 받는 중 표시. 높이가 바뀌지 않게 한다(기존 점멸 주석 참고).
  - `error`: 같은 자리에 실패 문구와 "다시 시도" 버튼. 누르면 `retry` 키를 올려 다시 받는다.
  - `ready`인데 그릴 앱이 없음(`all.length === 0`): 기록 부족 문구. 1달 보기에서 `null`을 돌리던 것을 없앤다(빈 칸 금지). 기간 줄은 남겨 다른 기간을 고를 수 있게 한다.
  - `ready`이고 그릴 것 있음: 지금과 같다.
- 판정은 문구가 아니라 상태 값과 `data-state` 속성(`loading`/`error`/`empty`)으로 한다. 시험도 이 속성으로 짚는다.
- 문구 후보는 구현자가 `docs/COPY-STYLE.md`에 맞춰 PR에 제안하고, 프리뷰 승인 뒤 확정한다.

시험(`PriceChart` 단위, `prefetchHistory` 모킹):

1. 풀리지 않은 프로미스 → `data-state="loading"`.
2. 거부 → `data-state="error"`, 다시 시도를 누르면 한 번 더 부르고 성공하면 차트가 그려짐.
3. 빈 결과 또는 점 1개 → `data-state="empty"`(1달에서도 `null`이 아님).
4. 정상 결과 → 차트(기존 시험 유지).
5. `fetchHistory`: 묶음에 브랜드 없음 → 빈 결과, 네트워크 실패/`!ok` → 예외. 캐시는 실패 뒤 다시 부름.

## 하지 않는 것

- API 변경, 만료 판정을 클라이언트로 옮기는 것.
- 주기적 폴링. 다시 보일 때만 본다.
- 새 분석 이벤트.

## 구현 순서

웹 구현자 한 번. 1과 2는 독립이라 한 PR 안에서 커밋을 나눈다. 360px 스크린샷에 기록 탭의 세 상태를 담는다.
