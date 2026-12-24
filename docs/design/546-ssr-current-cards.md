# 546. 서버가 지금 쓰는 카드(B)를 그리고 옛 카드(A)를 지운다

이슈: https://github.com/woowacourse-teams/2026-to-discount/issues/546

## 결론

- 시안 카드를 운영 기본값으로 올린다. `App`의 기본 `Card`를 `V2Card`, 기본 `mainClassName`을 `v2`로 바꾸고 `my-brands-v2.css`를 정적으로 import한다. 서버(`entry-server.jsx`)와 브라우저(`main.jsx`)가 같은 트리를 그리므로 `hydrateRoot` 하나로 이어받는다.
- `index.html`의 `data-home-wait` 숨김 스타일과 3초 타이머, `main.jsx`의 `drawB`·동적 import 갈래를 지운다.
- iOS 재배치 우회(`main.jsx` `relayout`, `api/ssr.js` `RELAYOUT`)는 지운다. 원인은 옛 카드의 컨테이너 단위(`cqw`) 글자였고, 시안 CSS에는 `cqw`, `container-type`이 없다. 프리뷰 iOS 실기로 확인한 뒤 지운다.
- "시안 조각을 못 받을 때의 화면"은 없어진다. 카드가 본 번들에 들어가 따로 받는 조각이 없다. 번들 자체를 못 받으면 서버 HTML이 그대로 남는다(지금보다 낫다).
- `?home=a`는 받지 않는다. 이벤트의 `props.home`은 늘 `v2`로 싣고 `home_forced`는 싣지 않는다.

## 지금 구조

- 서버: `web/api/ssr.js`가 `entry-server.jsx`의 `<App initial={data} />`(기본 `Card = CouponCard`)를 그리고 `couponCss` 링크와 `RELAYOUT` 스크립트를 붙인다. `scripts/ssr-template.mjs`가 `coupon-card-*.css` 주소를 찾아 넘기고, 못 찾으면 빌드를 멈춘다.
- 브라우저: `index.html`이 `#root`를 숨긴다. `main.jsx`가 `homeArm === 'v2'`면 `MyBrandsV2Shell` 조각을 받아 `#root`를 비우고 `createRoot`로 새로 그린다. 서버 HTML은 버려진다.
- `App.jsx:199`가 `coupon-card.css`를 마운트 뒤에 지연 로드한다.

## 바꿀 것

### 1. 서버와 브라우저가 B를 그린다

1. `App.jsx`: `import V2Card`, `import './shells/my-brands-v2/my-brands-v2.css'`, 기본값 `Card = V2Card`, `mainClassName = 'v2'`. `CouponCard` import와 `coupon-card.css` 지연 로드를 뺀다.
2. `entry-server.jsx`: 코드는 그대로(App 기본값이 B). 트리 모양 주석은 유지한다.
3. `main.jsx`: `currentHomeArm`, `releaseHomeWait`, `drawB`, `MyBrandsV2Shell` import, `relayout` 블록을 지운다. 갈래는 `ssr ? hydrateRoot : createRoot` 둘만 남긴다. `goLive()` 조건은 `!ssr`만.
4. `index.html`: 37~47행(숨김 스타일과 스크립트)을 지운다.
5. `api/ssr.js`: `couponCss`, `withCouponCss`, `RELAYOUT`을 지운다. `ssr-template.mjs`의 `couponCss` 탐색과 throw를 지운다. 시안 CSS는 본 CSS에 묶여 `<style>`로 인라인된다.
6. `MyBrandsV2Shell.jsx`는 지운다(기본값이 된 뒤 할 일이 없다).

### 2. 옛 카드 코드와 CSS를 지운다

- 지울 것: `CouponCard.jsx`, `couponCard.test.js`, `styles/coupon-card.css`, 옛 카드 전용 `couponLayout.test.js`(옛 카드 배치 검사면), `homeExperiment.js`·테스트(또는 `v2` 고정 상수로 축소), `base.css:3` 옛 카드 주석.
- 먼저 옮길 전역 규칙(`coupon-card.css`에 있으나 시안이 기댄다): `.menu-bar__item--on::after`(280), `.ce-note` 말줄임(278), `:root` 색 변수(`--bg` 348, `--surface`·`--ink`·`--text` 370). 옮길 곳은 `styles/base.css`. `.brand-grid { container-type }`(273)은 옛 카드 `cqw`용이라 옮기지 않는다. `.cc-*`, `.cc--compact`, `.cc-sheet*`는 시안이 쓰지 않으면 지운다.
- 구현자는 지우기 전에 `rg "cc-|cc--|ce-note|brand-grid" web/src`로 시안 쪽 사용처를 확인하고, 남는 클래스는 PR 본문에 적는다.
- 시안 주석의 "운영 카드(CouponCard.jsx …)와 같은 조건" 류 참조(`data.js`, `parts.jsx`, `V2Card.jsx`, `filters.js:407`)는 지워진 파일을 가리키므로 고친다.
- `web/package.json` `test` 사슬에서 지운 테스트를 뺀다(CHANGE-PROPAGATION §9).

## 변경 전파 묶음

- **§7 행동 이벤트**: `setHomeContext(homeArm, homeForced)`가 모든 이벤트에 `home`을 싣는다. `setHomeContext('v2', false)`로 고정해 값 모양을 지킨다. `verify-analytics-event-contract.mjs`가 초록인지 본다. 대시보드는 그대로.
- **§8 웹은 프리뷰 먼저**: 화면 변경이라 프리뷰와 승인을 거친다. API 변경은 없다.
- **§9 새 파일**: 새 테스트는 `test` 사슬에 넣는다.
- 나머지 묶음(확실성, 배너 모양 등)은 카드 컴포넌트를 바꾸지 않으므로 건드리지 않는다. `V2Card`가 쓰는 `filters.js` 판정은 그대로다.

## 테스트

1. SSR 결과에 B가 있다: `render(fixture)` HTML에 `class="v2"`인 `<main>`과 `v2-card`가 있고 `cc-ticket`이 없다. 양성 신호로 브랜드 이름 하나가 실제로 들어 있음을 함께 본다(빈 목록이 통과하지 않게).
2. 하이드레이션 일치: 같은 데이터로 서버 HTML을 만든 뒤 jsdom에서 `hydrateRoot`해 `onRecoverableError`가 한 번도 불리지 않는다.
3. `index.html`에 `data-home-wait`가 없다(되돌림 방지).
4. 템플릿에 `coupon-card` 링크가 없고 시안 CSS 규칙(`.v2-card`)이 인라인 `<style>`에 있다.

## 측정과 승인

- 모바일 LCP를 프리뷰에서 전(main)과 후로 같은 조건(Lighthouse 모바일, 3회 중앙값)으로 재 PR 본문에 적는다.
- 360px 스크린샷, iOS 사파리·카카오톡 인앱 실기 한 번(겹침 없음 확인). 겹치면 재배치 우회를 지우지 않고 이슈에 묻는다.
- 사용자 승인 뒤 병합한다.

## 하지 않는 것

- 카드 디자인 변경, API 변경, 브랜드 페이지 렌더 방식 변경.
