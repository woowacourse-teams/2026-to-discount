# 545. 브랜드 페이지 설명문의 최고 할인을 확정 금액으로

이슈: [#545](https://github.com/woowacourse-teams/2026-to-discount/issues/545). 영역: web. 코드는 `web/scripts/prerender.mjs` 한 파일과 시험 하나.

## 문제

`brandPage()`(321행)가 `Math.max(...offers.map((o) => o.amount))`로 `best`를 구해 설명문(`<meta name="description">`, og, twitter 설명)에 "최고 할인은 N원"으로 적는다. `qualifier`, `certainty`, `soldOut`, 묶음 행사를 보지 않는다.

- 2026-12-24 운영(이슈 본문): GS25는 쿠팡이츠 랜덤 7,000원이 적힌다. 확정은 요기요 5,500원.
- 열정국밥은 배민 특정메뉴 12,000원 하나뿐인데 "12,000원"이 적힌다. 확정 금액이 없다.
- 앱 카드는 `displayBestAmount(offers, include)`(`web/src/filters.js` 610행)로 랜덤, 특정메뉴, 품절, 불확정을 뺀다. 기본 `include = false`가 카드 기본값과 같다(`filters.test.js` 41행: 특정메뉴를 안 넣으면 확정 2,000원).

## 결정

1. **설명문 금액.** `best = displayBestAmount(offers.filter((o) => !isBundle(o)))`. 기본 포함값(`false`)을 쓴다.
   - 묶음 행사(1+1)를 뺀다. `comparisonAmount`(filters.js 308행)는 묶음의 `amount`를 그대로 돌려주는데, 그 값은 정렬용 값이다(`CouponCard.jsx` 46행, `OfferChip.jsx` 14행 주석). "최고 할인은 N원"에 섞이면 안 된다.
   - `best == null`이면 "최고 할인은 N원이고, " 구를 통째로 뺀다. 문장은 `…모아 비교했습니다. 선착순과 멤버십 할인, 최소주문 금액, 사용 기한까지 앱마다 확인할 수 있습니다.`가 된다. 대체 금액(액면 최댓값, 소진 최댓값)은 쓰지 않는다. 검색 결과는 조건을 함께 볼 수 없는 자리라 확정만 적는다.
   - 판정을 다시 짜지 않고 `filters.js`에서 불러 쓴다. `prerender.mjs`는 이미 `../src/apiBase.js`를 불러 쓴다. `filters.js`가 `pageNow.js`를 부르는데 Node 빌드에서 브라우저 전역을 건드리면 구현 때 드러난다(**구현자가 `node scripts/prerender.mjs` 실행으로 확인**). 건드리면 그 부분만 지연 참조로 바꾸지 말고 설계로 돌린다.
2. **할인 금액 줄(`offerSection` 260행)과 홈 대체 본문(`offerLine` 48행).** 오퍼 한 장의 사실을 적는 자리라 최고 판정은 하지 않는다. 지금도 `qualifier`를 괄호로 붙인다. 바꾸는 것은 두 가지다.
   - 묶음 행사: `won(o.amount)` 대신 `o.rawText`를 적는다(앱의 `amountText`, couponModel.js 220행과 같은 규칙). `rawText`가 비면 그 줄을 뺀다.
   - 앱 이름: `PLATFORM_LABEL[o.platform] ?? o.platform`이 자사 오퍼에서 `own`을 찍는다. `PLATFORM_LABEL`에 없는 `own`은 `OWN_LABEL`('자사앱', `web/src/platforms.js` 29행)로 적는다. 한 함수 `appLabel(platform)`으로 두 자리와 `brandPage`의 `apps`가 같이 쓴다. 제목의 앱 목록은 지금처럼 배달앱만 남긴다(328행 필터 유지).
   - 이슈 할 일 1의 "할인 금액 줄, 홈 대체 본문의 최고 금액"은 이 파일에 해당 자리가 `best` 하나뿐이다. 두 자리는 최고를 계산하지 않으므로 위 두 가지만 고친다.
3. **`listed`(459행)와 `brandBlock` 존재 조건은 바꾸지 않는다.** 금액을 읽은 오퍼가 하나라도 있으면 페이지를 만든다. 확정 금액이 없는 브랜드(열정국밥)도 페이지는 남고 설명문에서 금액만 빠진다. 페이지 수(sitemap 111 URL)가 그대로다.

## 번지는 범위

`docs/CHANGE-PROPAGATION.md`에 `prerender`나 `displayBestAmount` 묶음은 없다. `displayBestAmount`를 바꾸지 않고 불러 쓰기만 하므로 카드, 정렬, 숨기기, HOT 줄은 그대로다. api `OfferComparison.java`와 판정표(`certainty-cases.json`)도 건드리지 않는다. `docs/SEO-ACTIONS.md`의 같은 지적(713행 "어디를 고치나")은 `최대`만 빼라고 적었는데, 이 설계가 그보다 넓다(랜덤, 특정메뉴, 품절, 묶음까지). 문서 갱신은 구현 PR에 넣는다.

## 시험

`web/scripts/prerender.test.mjs`가 없으면 새로 만들고(`brandPage`는 이미 export), 있으면 거기에 넣는다. `node --test`로 돈다. 양성 신호: 금액 문장이 있는 경우를 먼저 단언해 "문장이 없다"가 함수가 아무것도 못 그려서가 아님을 보인다.

- 쿠팡이츠 `랜덤` 7,000원 + 요기요 확정 5,500원 → description에 `최고 할인은 5,500원`, `7,000원`은 description에 없음.
- 배민 `특정메뉴` 12,000원 하나 → description에 `최고 할인은`이 없고 `앱마다 확인할 수 있습니다`는 있음. 본문 `<dd>`에는 `12,000원 (특정메뉴)`가 남음.
- 묶음 행사(`kind: 'bundle'`, `rawText: '1+1'`, `amount: 9000`) + 확정 3,000원 → description은 3,000원, 본문 할인 금액 줄은 `1+1`, `9,000원`은 어디에도 없음.
- 자사 오퍼(`platform: 'own'`) → HTML에 `<h3>own</h3>`이 없고 `자사앱`이 있음.
- 품절 확정 8,000원 + 확정 4,000원 → 4,000원.

## 끝 조건

새 시험 통과, `npm test`(web) 초록. 배포 뒤 운영 `/brand/GS25` description이 5,500원, `/brand/열정국밥` description에 금액 문장 없음(구현 PR 후속 조치로 확인).

## 변경 이력

- 2026-12-24 (구현): 시험 파일 위치를 `web/src/prerenderBestAmount.test.js`로 했다. `web/scripts/run-node-tests.mjs`가 `src/*.test.js`만 돌려서 `scripts/` 아래 시험은 `npm test`에 안 걸린다(기존 `prerenderBreadcrumb.test.js`도 `src/`에 있다). `best`의 `isBundle` 거르기는 쓰지 않았다. `displayBestAmount`가 `comparable`로 이미 `kind !== 'discount'`를 뺀다. `filters.js`는 Node에서 그대로 불러와져 지연 참조 같은 우회가 필요 없었다.
