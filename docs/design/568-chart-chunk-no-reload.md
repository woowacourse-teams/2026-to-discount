# 568. 그래프 조각을 못 받아도 상세 시트를 연다

이슈: https://github.com/woowacourse-teams/2026-to-discount/issues/568

## 문제

- 카드를 누르면 `DetailSheet.jsx:56`이 `loadPriceChart()`로 그래프 조각(PriceChart, recharts)을 미리 받는다.
- 받기가 실패하면 Vite가 `vite:preloadError`를 쏘고, `main.jsx:42` 처리기가 조각을 가리지 않고 1분에 한 번 새로고침한다. 시트가 닫힌다.
- 그래프 칸에는 이미 `ChartBoundary.jsx`의 안내와 "다시 시도"가 있어 새로고침이 필요 없다.
- 새로고침하는 경로는 `client_error`를 남기지 않는다. `preventDefault()` 뒤 바로 `reload()`라 오류가 어디에도 안 간다.

## 사실(코드에서 확인)

- Vite의 `__vitePreload`는 의존 조각 받기 실패와 본 조각 import 실패 모두에서 `vite:preloadError`를 동기로 쏘고, 처리기가 `preventDefault()`하지 않으면 원래 오류를 그대로 던진다. 막지 않으면 `importRetry`(2회) → `loadPriceChart`의 `loadFailures` → `ChartBoundary`의 `chart_load` 보고로 이어진다. 경로는 이미 있다.
- 이벤트 하나만으로는 어느 `import()`에서 났는지 구조로 알 수 없다. 오류 문구의 URL로 가르면 조각 파일 이름(해시) 규칙에 묶인다(AGENTS.md 2: 문구로 짚지 않는다).
- `reportError`는 같은 `kind:message`를 페이지당 한 번만 보낸다.

## 결정

### 1. 그래프 조각을 받는 동안은 새로고침하지 않는다

- 새 모듈 `web/src/chunkReload.js`를 둔다. 두 가지를 낸다.
  - `withoutReload(load)`: `load()`를 부르는 동안 모듈 안 카운터를 올리고, promise가 끝나면(성공, 실패 모두) 내린다.
  - `reloadOnce(kind, error)`: 지금 `main.jsx` 처리기 본문(sessionStorage `dk_chunk_reload`, 60초 가드)을 옮긴다. 새로고침 전에 `reportError(kind, error)`를 부른다. 새로고침했으면 `true`.
  - `reloadSuppressed()`: 카운터 > 0.
- `main.jsx` 처리기: `reloadSuppressed()`이면 아무것도 안 한다(`preventDefault` 안 함 → 오류가 `ChartBoundary`로 간다). 아니면 `reloadOnce('chunk_reload', event.payload)`가 `true`일 때 `preventDefault()`.
- `loadPriceChart`의 기본 `load`를 `() => withoutReload(() => import('./PriceChart.jsx'))`로 바꾼다. `priceChartImport.test.js`의 정규식(`import('./PriceChart.jsx')`가 이 파일에 있음)은 그대로 맞는다.
- 출처를 "부른 자리"로 가른다. 문구, URL, 조각 이름을 읽지 않는다.

### 2. "다시 시도"가 또 받기 실패면 그때 새로고침한다

- 배포로 옛 그래프 조각이 지워졌으면 같은 옛 URL을 다시 받으므로 "다시 시도"는 계속 실패한다(옛 index.html이 옛 해시를 들고 있다). 새 index.html을 받는 길은 새로고침뿐이다.
- 첫 실패에서는 새로고침하지 않는다. 네트워크 일시 끊김은 "다시 시도"로 풀린다.
- `DetailSheet`의 `retryChart`가 부르는 lazy 로더를 `() => loadPriceChart().catch((e) => { reloadOnce('chart_reload', e); throw e })`로 감싼다. 처음 그리기(attempt 0)는 감싸지 않는다.
  - 즉 "다시 시도"를 눌러 받기가 또 실패했을 때만 새로고침한다. 60초 가드는 다른 조각과 같은 키를 쓴다(무한 새로고침 방지 하나로).
  - 렌더 오류(`chart_render`)는 `loadPriceChart`가 아니라 렌더에서 나므로 이 catch에 안 걸린다.

### 3. `client_error`는 경우마다 한 건

- 그래프 막힘: `ChartBoundary.componentDidCatch`가 `chart_load` 한 건. 미리 받기(`DetailSheet.jsx:56`)의 `.catch(() => {})`는 그대로 삼킨다(보고하지 않음). 탭을 열 때 lazy가 다시 받아 실패하면 경계가 보고한다.
- 필터 시트 막힘: `reloadOnce`가 새로고침 직전에 `chunk_reload` 한 건. 새로고침 뒤에는 가드로 다시 새로고침하지 않으므로 다시 실패하면 기존 경로(`unhandledrejection` 또는 최상위 `ErrorBoundary`)가 보고한다.
- 새로고침 직전 보고가 전송되는지: `track`이 `sendBeacon`/`keepalive`로 나가는지 구현자가 확인한다. 아니면 `reloadOnce`에서 전송을 기다리지 말고 `analytics.js`의 즉시 비우기(있으면)를 부른다. 확인하지 않은 가정이다.

## 묶음(CHANGE-PROPAGATION)

- `docs/CHANGE-PROPAGATION.md`에 조각 새로고침이나 lazy 묶음은 없다. 이번에 새 묶음을 만들지 않는다.
- 같이 볼 자리: `lazyRetry.js` 머리 주석("옛 청크는 main.jsx가 새로고침으로 푼다")을 "그래프 조각은 예외, chunkReload.js"로 고친다. 다른 lazy 조각(FilterSheet, SurveyDock 등)은 `withoutReload`로 감싸지 않으므로 지금처럼 새로고침한다.

## 테스트

- `chunkReload.test.js`(node:test, `window`/`sessionStorage`/`location` 바꿔 끼움)
  - `withoutReload` 진행 중 `reloadSuppressed()`가 참, 성공과 실패 뒤 모두 거짓.
  - `reloadOnce`: 첫 호출 새로고침+`reportError` 한 번, 60초 안 두 번째는 새로고침 안 함.
- `loadPriceChart.test.js`: 기본 로더가 `withoutReload`를 거치는지(받는 동안 `reloadSuppressed()` 참).
- 처리기 판단을 `main.jsx`에서 `chunkReload.js`의 `onPreloadError(event)`로 빼서 테스트한다: 억제 중이면 `preventDefault` 안 함, 아니면 함.
- 끝 조건의 화면 확인(390px, 요청 막기)은 프리뷰에서 손으로 한다: 그래프 막으면 시트 열림+기록 탭 안내, 필터 막으면 한 번 새로고침, 두 경우 PostHog `client_error` 한 건.

## 열린 질문

- **카운터 방식의 빈틈**: 그래프를 받는 동안 다른 조각(필터 시트)이 동시에 실패하면 그 한 번은 새로고침하지 않는다. 카드를 누른 직후 필터를 누르는 경우라 드물다고 봤다. 받아들일지.
- **새로고침 직전 `client_error`가 실제로 도착하는지** 확인 전.
