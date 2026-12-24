# 542. 웹: 부르는 곳 없는 코드와 CSS 지우기

이슈 #542. 화면을 바꾸지 않고 `web/`의 죽은 코드, 끝난 임시 측정, 참조 없는 정적 파일을 지운다. 동작이 바뀌는 것은 6번(새벽 안내 판정 시각) 하나다.

## 번지는 범위 (CHANGE-PROPAGATION)

- **7. 행동 이벤트(analytics)**: `page_exit`의 `props.ga`를 뺀다. 이벤트 이름은 그대로라 `ALLOWED_EVENTS`와 `verify-analytics-event-contract.mjs`는 고치지 않는다. 속성만 빠지므로 api 쪽 변경이 없다.
- **쿠팡이츠 공유 링크 두 자리**: `COUPANGEATS_LINK`와 `coupangeatsLink()`는 건드리지 않는다. 허브 장치만 지우므로 `offerChip.snapshot.json`, `scripts/coupangeats_link.py`와 맞출 일이 없다.
- `web/src/*.test.js` 사슬: 새 시험 파일을 만들면 `web/package.json` `test`에 넣는다. 기존 파일에 더하면 할 일이 없다.

## 할 일과 결정

### 1. GA 임시 측정 제거
- `web/src/analytics.js`: `import { gaState }`와 `sendExit()`의 주석 두 줄, `props: { ga: gaState() }`를 지운다. `page_exit`는 `dwellMs`만 보낸다.
- `web/src/ga4.js`: `loaded`, `gaState`, `script.onload`, `script.onerror`를 지운다. GA4 자체(ADR-002)는 남긴다.

### 2. 허브 링크 장치 제거 (`offerLink.js`)
- 근거: `HUB_LINK_MARKERS`에는 `coupangeats`만 있다. `offerLink()`는 쿠팡이츠를 첫 줄에서 `coupangeatsLink()`로 돌려보내므로 `hubLinks[...]` 칸에 닿는 플랫폼이 없다. 시험 `auditCharacterization.test.js:91`이 이미 그렇게 고정해 두었다.
- 지울 것: `HUB_LINK_MARKERS`, 그 위 주석(62~74행), `let hubLinks`, `setHubLinks`, 사다리의 `hubLinks[offer.platform]` 줄, `offerLink` 문서 주석의 "→ 허브".
- 부르는 쪽 세 곳:
  - `App.jsx` 37행 import, 297행과 320행의 `setHubLinks(...)`. `setBanners`는 남긴다(배너는 그대로 그린다). 318행 주석도 고친다.
  - `entry-server.jsx` 10행과 30행.
  - `main.jsx` 8행과 111행.
- 시험: `auditCharacterization.test.js`의 `setHubLinks` 시험 세 개(91, 102, 107행)를 지운다. 91행이 지키던 결론("쿠팡이츠는 허브로 안 간다")은 `offerLink` 쿠팡이츠 시험이 이미 지키는지 확인한다. 없으면 "배너가 있어도 쿠팡이츠 오퍼 링크는 `COUPANGEATS_LINK`"를 한 줄로 남긴다.
- 위험: 쿠팡이츠 말고 다른 플랫폼에 허브 마커를 다시 넣을 계획은 없다. 필요해지면 그때 다시 만든다.

### 3. 부르는 곳 없는 함수
- `historyChart.js`의 `overlayModel`: 저장소 안에서 부르는 곳도 시험도 없다. 지운다. 지운 뒤 `overlayModel`만 쓰던 내부 도우미가 남으면 그것도 지운다.
- 시험만 부르는 export: 구현자가 `web/src`의 export를 하나씩 찾아 제품 코드에서 안 부르는 것을 PR 본문에 표로 적는다. 지울지는 한 개씩 판단하고, 판단이 서지 않으면 남기고 표에만 적는다.
- `pushNotifications.js`의 `refreshExistingSubscription`은 **지우지 않는다**. 앱 시작 때 구독을 새로 고치는 연결이 빠졌을 수 있다. PR 후속 조치에 "연결할지 지울지 정하기"로 적는다.

### 4. 참조 0건 정적 파일
- `web/public/fonts/BMDOHYEON.woff`, `web/public/main_logo_old.png`를 지운다.
- 지우기 전에 확장자를 뺀 이름(`BMDOHYEON`, `main_logo_old`)으로 `web/` 전체(`index.html`, `scripts/`, `public/` 안 HTML, CSS `url()` 포함)를 찾아 0건임을 PR에 적는다. 0건이 아니면 지우지 않는다.

### 5. 지워진 화면의 CSS
- 다섯 파일이 모두 죽은 것은 아니다. `filter-sheet.css`는 `FilterSheet.jsx`와 `PriceChart.jsx`(app-pick)가, `topbar-b.css`는 `TopBarB.jsx`가 쓴다. **파일째 지우지 않고 규칙 단위로 지운다.**
- 판정: 규칙의 선택자에 있는 클래스 이름 각각을 `web/src`의 `.jsx`/`.js`에서 찾는다. 동적 이름(`` `cat-bar__item--${x}` ``, `className` 조합)도 접두사로 찾는다. 선택자의 클래스가 하나라도 살아 있으면 그 규칙은 남긴다.
- `web/public/design/ui-kit/index.html`에 같은 클래스가 있어도 참조로 치지 않는다(정적 견본).
- 파일 안 규칙이 모두 죽으면 파일과 `App.css`의 `@import`를 함께 지운다.
- PR 본문에 파일마다 지운 바이트와 남긴 클래스를 적는다.

### 6. 새벽 안내를 서울 시각으로
- `App.jsx` 221~222행 `new Date().getHours() < 7`은 기기 시간대를 쓴다. 해외 기기에서 틀린다.
- `seoulDate.js`에 `seoulHour(now = new Date())`를 더한다. `Intl.DateTimeFormat('en-US', { timeZone: 'Asia/Seoul', hour: 'numeric', hourCycle: 'h23' })`로 0~23 숫자를 낸다. `seoulDate.js`는 recharts를 안 부르는 첫 화면 묶음이라 자리가 맞다.
- `App.jsx` 두 곳을 `seoulHour() < 7`로 바꾼다.
- 시험: `seoulDate`를 시험하는 파일(없으면 새 파일, `test` 사슬에 넣음)에 `seoulHour(new Date('2026-12-24T21:30:00Z')) === 6`, `seoulHour(new Date('2026-12-24T22:00:00Z')) === 7`, 자정(`15:00Z` → 0)을 넣는다. 기기 시간대와 무관하게 통과해야 하므로 `TZ=America/New_York`에서도 돌려 본다.

## 끝 조건과 확인
- 지운 이름(`gaState`, `setHubLinks`, `hubLinks`, `HUB_LINK_MARKERS`, `overlayModel`, `BMDOHYEON`, `main_logo_old`, 지운 CSS 클래스)을 `web/`, `api/`, `scripts/`에서 찾으면 0건. `docs/design/`의 옛 설계(173, 291)는 당시 기록이라 고치지 않는다.
- `web`의 `npm test`, `npm run build`, `npm run lint` 통과.
- 프리뷰에서 홈, 필터 시트, 상단 분류 줄, 브랜드 상세 시트, 새벽 안내가 전과 같다(스크린샷 전후 비교).
- 쿠팡이츠 칩과 배너를 누르면 `COUPANGEATS_LINK`로 간다.

## 하지 않는 것
- `refreshExistingSubscription` 연결 또는 삭제.
- GA4 제거(ADR-002의 조건 별도).
- `public/design/ui-kit/` 견본 정리.
