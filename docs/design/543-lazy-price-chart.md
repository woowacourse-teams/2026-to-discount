# 543 그래프 라이브러리를 상세 시트를 열 때 받는다

결론: `prefetchHistory`와 이력 캐시를 recharts 없는 모듈 `historyCache.js`로 뗀다. `PriceChart.jsx`는 다시 시도할 수 있는 지연 로더로 부른다. 시트가 뜨면 이력과 그래프 조각을 함께 받기 시작한다. 받기에 실패하면 할인 기록 칸에 다시 시도 버튼을 둔다. 웹만 바뀌고 API는 그대로다.

이슈: https://github.com/woowacourse-teams/2026-to-discount/issues/543

## 지금 상태 (코드에서 확인)

- `web/src/shells/my-brands-v2/PriceChart.jsx` 2행이 recharts를 정적으로 부른다. recharts를 부르는 파일은 `web/src`에서 이 파일 하나다.
- 같은 파일 24~34행에 `historyCache`(Map)와 `prefetchHistory`가 있다.
- `V2Card.jsx` 11행은 `prefetchHistory` 하나만 쓰려고 `PriceChart.jsx`를 정적으로 부른다. 홈 카드가 뜨려면 recharts가 다 받아져야 하는 원인이 이 줄이다.
- `DetailSheet.jsx` 8행은 기본 내보내기(`PriceChart`)와 `prefetchHistory`를 둘 다 정적으로 부른다. 그래프는 `histSeen`(할인 기록 탭을 처음 연 뒤)일 때만 그린다(99행).
- 기존 지연 로딩은 `App.jsx`의 `lazy(() => importRetry(() => import(...)))` 꼴이다. `lazyRetry.js`의 `importRetry`는 한 번만 다시 시도하고 그래도 안 되면 던진다.
- `React.lazy`는 실패한 promise를 들고 있어서, 한 번 실패하면 같은 lazy 컴포넌트는 다시 그려도 계속 실패한다. 할 일 2(다시 시도)는 기존 꼴만으로는 안 된다.

## 바꾸는 것

### 1. `historyCache.js` 새로 둠 (`web/src/shells/my-brands-v2/historyCache.js`)

- `PriceChart.jsx` 24~34행의 `historyCache`와 `prefetchHistory`를 그대로 옮긴다. 동작(2w는 1m으로 받음, null 실패는 캐시에서 지움)은 바꾸지 않는다.
- 부르는 것은 `../../api.js`의 `fetchHistory` 하나다. recharts와 React를 부르지 않는다.
- `PriceChart.jsx`는 `prefetchHistory`를 이 모듈에서 부른다. `PriceChart.jsx`에서 `prefetchHistory`를 다시 내보내지 않는다. 내보내면 정적으로 부르는 자리가 다시 생겨도 눈에 안 띈다.
- `windowDates`, `rowsOf`는 순수 함수라 테스트가 부를 수 있다. 지금 이 둘을 부르는 테스트가 있으면 `PriceChart.jsx`에 그대로 둔다(테스트가 recharts를 받는 것은 상관없다).

### 2. 다시 시도할 수 있는 그래프 로더 (`web/src/shells/my-brands-v2/loadPriceChart.js`)

```js
let p = null
export function loadPriceChart() {
  p ??= importRetry(() => import('./PriceChart.jsx')).catch((e) => { p = null; throw e })
  return p
}
```

- 받은 모듈 promise를 들고 있다가 실패하면 비운다. 다음 호출이 새로 받는다(`historyCache`의 null 처리와 같은 방식).
- `DetailSheet.jsx`에서 `React.lazy`를 모듈 맨 위에 한 번 만드는 꼴은 쓰지 않는다. 앞에서 적은 대로 실패가 영구히 남기 때문이다.
- 대신 `DetailSheet` 안에 `const [attempt, setAttempt] = useState(0)`를 두고 `const Chart = useMemo(() => lazy(loadPriceChart), [attempt])`로 만든다. 다시 시도하면 `attempt`를 올려 새 lazy를 만든다. 성공한 뒤에는 `loadPriceChart`가 같은 promise를 돌려줘서 다시 받지 않는다.

### 3. `DetailSheet.jsx` 변경

- 8행의 정적 import를 지운다. `prefetchHistory`는 `historyCache.js`에서 부른다.
- 47행의 미리 받기 effect에서 `prefetchHistory(card.name)`와 함께 `loadPriceChart().catch(() => {})`를 부른다. 시트가 뜨는 순간 그래프 조각을 받기 시작하고, 실패는 여기서 삼킨다(탭을 열 때 다시 받는다).
- 99행을 다음 꼴로 바꾼다.
  - `histSeen`이면 `<ChartBoundary key={attempt} onRetry={() => setAttempt((n) => n + 1)}><Suspense fallback={...}><Chart brand={card.name} now={now} /></Suspense></ChartBoundary>`.
  - `ChartBoundary`는 이 파일 안의 작은 클래스 컴포넌트(오류 경계)다. 오류가 나면 다시 시도 버튼을 보인다. 저장소 안에 쓸 만한 오류 경계가 이미 있으면 그것을 쓴다.
- Suspense 대기 자리: 그래프 칸(`.v2-hist__chart`)과 같은 높이의 빈 자리. 시트 높이는 두 탭 중 긴 쪽에 맞추므로(97행 주석) 대기 자리가 높이를 바꾸면 시트가 뛴다. 칸 높이를 CSS에서 가져와 맞춘다.
- 다시 시도 버튼 문구는 구현자가 정하지 않는다. PR에 후보를 제안한다(역할 규칙). 후보: "그래프를 불러오지 못했어요" + "다시 시도".
- 실패를 `track`으로 남길지: 이번에는 남기지 않는다. 기존 `client_error` 수집이 잡는지는 리뷰 포인트로 둔다.

### 4. `V2Card.jsx` 변경

- 11행을 `import { prefetchHistory } from './historyCache.js'`로 바꾼다. 카드를 누를 때는 이력만 미리 받는다. 그래프 조각은 받지 않는다(시트가 뜨면 3의 effect가 받는다). 누를 때부터 받으면 카드만 누르고 시트를 안 여는 경우가 거의 없어 이득이 작고, 첫 화면 측정에 섞일 수 있다.

## 같은 묶음 (CHANGE-PROPAGATION)

- `docs/CHANGE-PROPAGATION.md`에 `PriceChart`, recharts, 지연 로딩을 다루는 묶음은 없다(검색 결과 0건).
- 같이 움직여야 하는 자리는 코드 안에서 찾았다. `prefetchHistory`를 부르는 세 곳(`V2Card.jsx`, `DetailSheet.jsx`, `PriceChart.jsx`)을 이번에 모두 바꾼다. 하나라도 `PriceChart.jsx`에서 정적으로 부르면 recharts가 첫 화면으로 돌아온다.
- `useChartScrub.js` 주석이 말하는 `BestHistoryChart`는 `web/src`에 recharts import가 없다(검색 결과 `PriceChart.jsx` 하나). 이번 범위 밖이다.

## 테스트 (결론을 박는 자리)

1. **첫 화면 조각에 recharts 없음 (빌드 검사 테스트):** `vite build` 결과의 `manifest.json`(빌드가 만드는 조각 목록)을 읽는다. 진입 조각과 그 정적 import를 따라간 조각들 중 recharts 모듈을 담은 것이 없음을 확인한다.
   - 양성 신호를 먼저 증명한다: 같은 manifest에서 recharts가 담긴 조각이 하나는 있고(`PriceChart.jsx`의 동적 조각), 그 조각은 진입 조각에서 정적으로 닿지 않는다. recharts 조각을 하나도 못 찾으면 테스트는 실패한다("없다"를 못 본 것으로 통과시키지 않기 위함).
   - manifest를 켜야 하면 `vite.config`에 `build.manifest`를 켠다. 이미 빌드 결과를 읽는 테스트가 있으면 그 꼴을 따른다.
   - 시안 셸(`MyBrandsV2Shell.jsx`)은 `main.jsx` 135행에서 동적으로 받는다. 검사 기준은 운영 진입 조각과 시안 셸 조각 둘 다다. 시안 셸 조각의 정적 import에도 recharts가 없어야 이슈의 "시안 조각" 문제가 풀린다.
2. **`historyCache.js` 단위 테스트:** 같은 브랜드, 같은 기간 두 번 부르면 요청 하나. null이면 다음 호출이 다시 요청. `2w`는 `1m`으로 요청. 옮기기 전 동작과 같음을 박는다.
3. **`loadPriceChart` 단위 테스트:** import가 한 번 실패하면 다음 호출이 새로 부른다. 성공한 뒤 다시 부르면 같은 promise.
4. **정적 import 금지 검사:** `web/src`에서 `PriceChart.jsx`를 정적으로 부르는 파일이 없음(테스트 파일 제외). 문자열 검색이 아니라 import 문 꼴(`from './PriceChart.jsx'`)로 짚는다. 1이 있으면 겹치지만, 1은 빌드가 필요해 느리다. 4는 빠르게 먼저 실패하는 자리다.

## 측정 (PR에 적을 것)

- 같은 조건으로 전과 후를 잰다: 같은 기기 설정(PageSpeed Insights 모바일 또는 Lighthouse 모바일 기본), 같은 주소, 세 번 재서 가운데 값.
- 적을 값: 시안 셸 조각 크기(바이트와 gzip), 새 그래프 조각 크기, 모바일 점수, LCP.
- 전 값은 이슈의 433,802바이트, 점수 50, LCP 5.5초(2026-12-24 08:10)를 쓰지 않고 다시 잰다. 조건이 같았는지 모르기 때문이다. 이슈 값은 참고로만 같이 적는다.
- 프리뷰 배포에서 재면 운영과 캐시, CDN 조건이 다를 수 있다. 어디서 쟀는지 적는다.

## 끝 조건 확인

- 첫 화면 받는 코드에 recharts 없음: 테스트 1.
- 할인 기록 탭이 전과 같게 보임: 프리뷰에서 360px 스크린샷 전과 후(그래프 첫 그리기 애니메이션, 기간 줄, 앱 줄). 웹 화면은 프리뷰와 승인을 거친다(`docs/WORKFLOW.md`).
- 실패 후 다시 시도: 개발 도구에서 그래프 조각 요청을 막고 탭을 연 화면, 막음을 풀고 다시 시도를 누른 화면.

## 하지 않는 것

- API 수정. 이력 응답 형태는 그대로다.
- recharts를 다른 라이브러리로 바꾸거나 recharts 안에서 덜어내기.
- 카드 누름 때 그래프 조각 미리 받기(4절의 이유).

## 열린 질문

- 다시 시도 문구: 구현자가 후보를 PR에 올리고 사용자가 정한다.
- 그래프 조각 받기 실패가 PostHog `client_error`로 잡히는지: 리뷰 때 확인.
