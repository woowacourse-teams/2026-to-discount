# 508. 반응 집계에 자사앱과 네이버페이 클릭 싣기

이슈: #508. 상태: 승인(2026-12-09 사용자 지시로 올리고 바로 승인).

## 1. 문제

- 웹 `offer_link_click`은 자사 행사에 `platform: own`, 네이버페이 현장결제에 `via: naverpay`를 보낸다(`web/src/offerLink.js:241-242`). API 허용 목록에도 있다.
- `scripts/insight_behavior.py`는 `PLATFORMS`를 배달앱 넷으로 고정하고(`:24`) 그 밖의 클릭을 `if p not in plat: continue`(`:98`)와 `if p in plat`(`:92`)에서 버린다.
- 그래서 `behavior.json`에 자사앱과 네이버페이 칸이 없다. 운영 콘솔(beggars-ops #133)은 `own`, `naverpay` 이름과 색을 이미 갖췄다.
- 지금 출력의 "0"은 관측이 아니라 미관측이다. 클릭이 있어도 칸 자체가 없다.

## 2. 분류 규칙

클릭 하나의 반응 칸은 함수 하나(`reaction_key(pr)`)로 정한다.

| `platform` | `via` | 칸 |
|---|---|---|
| 배달앱 넷 중 하나 | 무엇이든 | 그 앱 |
| `own` | `naverpay` | `naverpay` |
| `own` | 그 밖(`none`, 없음) | `own` |
| 그 밖 | | 버림(지금과 같음) |

- 둘은 겹치지 않는다. 네이버페이 클릭은 `own`에 세지 않는다.
- 구조(`platform`, `via` 값)로 가른다. 문구나 브랜드 이름을 보지 않는다.

## 3. 바꾸는 것 (`scripts/insight_behavior.py`만)

- 상수: `PLATFORMS`(배달앱 넷)는 그대로 둔다. `EXTRA = ("own", "naverpay")`, `REACTION = PLATFORMS + EXTRA`를 새로 둔다.
- `plat`, `clickers`를 `REACTION` 키로 만든다. 루프 아래쪽(`:98` 이후)의 `p`를 `reaction_key(pr)`로 바꿔, `CLICKS` 이벤트가 여섯 칸으로 세어지게 한다.
  - 배너 노출, 클릭, 닫음도 같은 키로 센다. 자사, 네이버페이 배너가 없으면 0으로 나온다.
- 출력:
  - `platforms`: `list(REACTION)` (여섯). 콘솔이 열 순서로 쓴다.
  - `platformReaction`: 여섯 칸.
  - `weeklyClicks[].byPlatform`: 여섯 칸. 주간 클릭 열도 콘솔 반응 탭에 같은 열로 그리기 위함.
- 그대로 두는 것(배달앱 넷 전용, 이슈 "할 일" 2번째):
  - `brands[].byPlatform`, `weeklyClicks[].topBrands`, `topBrandsTotal`: 앱 합(`all`)과 앱별이 어긋나지 않게 네 앱만 센다는 `:92` 주석 규칙 유지.
  - 금액대, 배너 대 카드, 깔때기, 재방문: 지금도 앱과 무관하게 세어 바뀌지 않는다. 깔때기 `click` 단계는 이미 자사 클릭을 포함한다.
- 출력에 `deliveryPlatforms: list(PLATFORMS)`를 더한다. 콘솔이 브랜드 표를 `platforms`로 돌다 빈 칸을 만나지 않게, 네 앱 전용 필드의 키 목록을 따로 밝히기 위함.

## 4. 번지는 곳

- `docs/CHANGE-PROPAGATION.md`에 이 스크립트 묶음은 없다.
- 소비자: API `InsightAdminController`는 파일을 그대로 내려주므로 바꿀 것 없음. 이 저장소 web은 이 필드를 읽지 않는다(grep `platformReaction` 결과 문서뿐).
- 운영 콘솔(beggars-ops)은 #133으로 받을 준비가 끝났다. `deliveryPlatforms`를 쓸지는 콘솔 쪽 후속이다.
- `docs/metrics/INSIGHT-BEHAVIOR.md`의 `platformReaction` 설명에 "자사앱(`own`), 네이버페이(`naverpay`) 포함, 브랜드 앱별 칸은 배달앱 넷" 한 줄을 같은 PR에서 고친다.

## 5. 시험 (`demo()`에 더함)

- `offer_link_click` `platform=own, via=none` 3건, `platform=own, via=naverpay` 2건, `platform=baemin` 1건:
  - `platformReaction.own.clicks == 3`, `naverpay.clicks == 2`, `baemin.clicks == 1`. 겹치지 않음.
  - `clickers`가 칸별로 1.
  - `weeklyClicks[0].byPlatform`의 `own`, `naverpay`가 3, 2.
  - `platforms`가 여섯 칸, 순서 `baemin, coupangeats, yogiyo, ddangyo, own, naverpay`.
- 같은 자료에서 `brands[0].byPlatform`이 네 키뿐이고 `topBrandsTotal`에 `own`이 없음(배달앱 전용 유지의 양성 신호).
- 기존 단언(`byPlatform == {네 앱}`)은 그대로 통과해야 한다.

## 6. 하지 않는 것

- 웹 이벤트, API 허용 목록 변경 없음.
- 콘솔 화면 변경 없음(beggars-ops 몫).
