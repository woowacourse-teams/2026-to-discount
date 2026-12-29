# 588. 응답 없는 조회 요청을 10초 뒤 끊는다

이슈: [#588](https://github.com/woowacourse-teams/2026-to-discount/issues/588)

## 문제

웹 조회 요청(`web/src/api.js`의 `fetchBrands`, `fetchBanners`, `historyBundle`, `fetchHistory`)과 `web/index.html`이 먼저 보내는 배너 요청(`window.__bannersEarly`)에 시간 제한이 없다. 서버가 연결만 받고 응답하지 않으면 promise가 끝나지 않는다. 그래서 화면이 "불러오는 중"에 멈추고 오류 안내와 다시 시도 버튼이 나오지 않는다. 실패가 아니라 "아직"으로 남는 것이 문제다(AGENTS.md: 값을 조용히 잃는다).

## 결정

1. `api.js`에 내부 함수 하나를 둔다.
   ```js
   const TIMEOUT_MS = 10_000
   function timeoutSignal() {
     return typeof AbortSignal !== 'undefined' && typeof AbortSignal.timeout === 'function'
       ? AbortSignal.timeout(TIMEOUT_MS) : undefined
   }
   ```
   조회 네 곳의 `fetch(url)`를 `fetch(url, { signal: timeoutSignal() })`로 바꾼다. `signal: undefined`는 제한 없는 지금 동작과 같다(옛 브라우저).
2. 시간 제한은 본문 읽기(`res.json()`)까지 덮는다. `AbortSignal.timeout`은 응답 머리를 받은 뒤에도 본문 스트림을 끊으므로 따로 두지 않는다.
3. `index.html`의 먼저 보내는 배너 요청에도 같은 10초를 건다. 인라인 스크립트라 같은 판별을 ES5로 쓴다.
   ```js
   var s = window.AbortSignal && AbortSignal.timeout ? AbortSignal.timeout(10000) : undefined
   window.__bannersEarly = fetch('…/api/banners', { signal: s }).then(…).catch(function () { return null })
   ```
   끊기면 기존 `catch`가 `null`을 돌리고 `fetchBanners`가 한 번 더 부른다. 그 재요청에도 10초가 걸리므로 배너는 최악 20초 뒤 실패로 끝난다. 배너는 첫 화면을 막지 않으므로 받아들인다.
4. 끊긴 요청은 `AbortError`/`TimeoutError` 예외로 끝난다. 기존 실패 경로가 그대로 받는다.
   - `historyBundle`: `e.cause !== 404`이므로 `bundle = null`로 되돌려 다음 호출에서 다시 받는다. `fetchHistory`는 묶음 실패를 삼키고 브랜드별 요청으로 넘어가며, 그 요청도 10초 제한이다. 1달 기록은 최악 20초 뒤 예외.
   - `fetchBrands`: 예외가 화면의 기존 오류 안내와 다시 시도 버튼으로 간다. 화면 코드는 고치지 않는다.
5. 빼는 것: 제보, 설문 전송. 서버가 저장한 뒤 끊기면 사용자가 다시 보내 같은 내용이 두 번 남을 수 있다. 서버 렌더링(`entry-server.jsx`)은 이미 2.5초 제한이 있어 손대지 않는다.

## 번지는 범위

`docs/CHANGE-PROPAGATION.md`에 `api.js` 조회 요청이나 시간 제한을 묶은 항목은 없다. 같은 요청을 두 자리가 보내는 `index.html`과 `api.js`의 배너 요청은 이번에 함께 고친다. 새 테스트 파일은 만들지 않고 이미 `test` 사슬에 있는 `web/src/api.test.js`에 더한다.

## 테스트 (`web/src/api.test.js`)

`load()`의 가짜 `fetch`가 두 번째 인자를 받아 `signal`을 기록하게 하고, `signal`이 끊기면 거부하는 "응답 없는 서버"를 만든다. 실제 10초를 기다리지 않도록 `AbortSignal.timeout`을 짧은 값으로 바꾸는 대신, 가짜 `fetch`가 받은 `signal`을 직접 확인한다.

- 네 요청(`fetchBrands`, `fetchBanners`, 1달 `fetchHistory`, 전체 기간 `fetchHistory`)이 모두 `AbortSignal` 인스턴스를 넘긴다. 부재 주장 전에 양성 신호: 가짜 `fetch`가 실제로 불렸는지(`calls.length`)를 먼저 단언한다.
- 응답 없는 서버: 가짜 `fetch`가 `signal`의 `abort` 이벤트에서만 거부한다. `AbortSignal.timeout`을 시험 동안 `(ms) => AbortSignal.timeout(10)` 으로 바꿔 끼우고, 네 요청이 모두 거부로 끝남을 단언한다. 바꿔 끼울 때 넘어온 `ms`가 `10000`인지도 기록해 단언한다.
- `AbortSignal.timeout`이 없으면(시험에서 지움) `signal`이 `undefined`로 넘어가고 요청은 지금처럼 성공한다.
- 끊긴 묶음은 다음 호출에서 다시 받는다(기존 네트워크 실패 시험과 같은 구조).
- `index.html`: 인라인 스크립트에 `AbortSignal.timeout(10000)`과 `signal`이 있는지 구조로 짚는 단언 한 줄(문자열 포함 검사). 기존 first-paint 검사가 같은 파일을 읽으면 그쪽에 더한다.

## 화면 확인

프리뷰에서 API 주소를 응답 없는 서버(예: 연결만 받는 로컬 `nc -l`)로 돌려, 10초 뒤 브랜드 목록 자리에 기존 오류 안내와 다시 시도 버튼이 나오는지 본다. 웹 화면 변경이므로 프리뷰 승인을 거친다(`docs/WORKFLOW.md`).

## 하지 않는 것

- 재시도 횟수나 백오프 추가.
- 제보, 설문 전송의 시간 제한.
- 오류 안내 문구 변경.
