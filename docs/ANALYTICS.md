# 수집 데이터 명세

분석하려는 사람이 먼저 알아야 할 것부터 적는다.

## 30초 요약

| 질문 | 답 |
|---|---|
| 무엇을 모으나 | 브라우저 행동 이벤트 32종 (`page_view`, `offer_link_click` 등) |
| 어디에 쌓이나 | **자체 원장** `events.jsonl`(단일 진실) + **PostHog**(탐색용) |
| 누구인지 아나 | 모른다. `visitorId`는 브라우저가 만든 난수, 지우면 끊긴다 |
| A/B는 어떻게 가르나 | 모든 이벤트의 `variant` 속성. **실험은 2026-09-15에 `a`로 끝났다.** 이후 값은 항상 `a` |
| 개발자 트래픽은 | `dev`(확실) 표시 + 원장 집계 때 세션 모양으로 추정. **지우지 않는다** |
| 판정은 무엇으로 | **원장**. PostHog는 탐색용 (아래 "왜 둘인가") |

**바로 쓰는 집계 명령**

```bash
cd <monorepo> && python scripts/experiments.py segments   # 차원별 전환율
python scripts/experiments.py compare --by variant        # A/B + z검정
python scripts/experiments.py --help                      # 나머지 명령
```

---

## 판단이 필요한 세 가지

### 1. 숫자가 어긋나면 원장이 맞다

같은 질문에 PostHog와 원장이 다른 답을 준다.

```
2026-08-20 실측
  PostHog  방문자 a 18명 / b 25명
  원장     방문자 a 13명 / b 22명
```

원장은 원본을 그대로 갖고 있어 판정 규칙을 나중에 고쳐 다시 셀 수 있다. PostHog는 보낸 시점의 속성이 박혀 있어 그럴 수 없다. 실제로 개발 트래픽 추정 규칙이 틀린 것으로 드러났을 때 원장만 되돌릴 수 있었다. 확정 수치는 원장으로 낸다.

> **PostHog의 07-29~08-06 이벤트 건수는 두 배다.** 초기 historical
> import가 그 구간에 두 번 들어갔다. 같은 이벤트를 나란히 세면 그대로
> 드러난다(`brand_expand`).
>
> ```
>        원장   PostHog
> 08-05   208      416    2.0x
> 08-06    89      170    1.9x
> 08-07    39       39    1.0x   ← 여기부터 일치
> ```
>
> `$insert_id`가 그 구간 이벤트에는 없어서(eventId 역이식이 08-16) PostHog가
> 중복을 못 걷었다. **방문자 수는 안 부푼다.** 같은 사람이 두 번 세지는 게
> 아니라 이벤트가 두 벌이라서다. 건수를 쓰는 지표만 조심하면 된다.

### 2. 표본이 작을 때 "1인당"은 거짓말한다

```
갈래 a  링크이동 16회 / 방문자 18명 = 0.89   ← 그럴듯해 보이지만
        실제로는 2명이 16회를 눌렀다
갈래 b  링크이동 10회 / 방문자 25명 = 0.40
        실제로는 4명이 10회를 눌렀다
```

**사람 수로 세라.** `uniqIf(distinct_id, event='offer_link_click')`이지 `countIf`가 아니다. 단 서버 인기순(`PopularityIndex`)의 사람 키(`ipHash`)는 날짜가 바뀔 때와 서버를 새로 띄울 때(재시작, 배포, 무중단 배포의 임시 인스턴스, `ClientFingerprint` 솔트를 프로세스마다 새로 뽑는다) 바뀐다. 그래서 7일 창은 날짜별(재시작별) 사람 수의 합에 가깝고, 24시간 창도 자정이나 배포를 걸치면 한 사람이 여럿으로 든다(#539).

### 3. 없는 이벤트는 안 쌓인 것이지 안 일어난 것이 아니다

서버 허용 목록(`ALLOWED_EVENTS`)에 없는 이름은 **조용히 버려진다.** 실제로 2026-08-20까지 필터와 담아보기 이벤트 6종이 그렇게 사라지고 있었다.

새 이벤트를 붙이면 `EventController.ALLOWED_EVENTS`도 같이 고쳐야 한다. `npm run test:event-contract`가 이 짝을 검사한다.

---

## 이벤트 32종

### 화면 진입과 이탈

| 이벤트 | 언제 | 붙는 값 |
|---|---|---|
| `page_view` | 페이지 로드 1회 | `inApp`(카카오톡 인앱), `standalone`(홈 화면 설치로 염) |
| `page_exit` | 탭을 떠날 때 | `dwellMs` (보고 있던 시간, 백그라운드 제외) |

### 무엇을 눌렀나

| 이벤트 | 언제 | 붙는 값 |
|---|---|---|
| `offer_link_click` | 할인 칩을 눌러 배달앱으로 나갈 때 | `brand`, `platform` + 어느 오퍼인지(09-17~): `amount`, `minOrder`, `qualifier`, `membership`, `tierMode`, `tiers`(구간 수), `best`, `held`, `soldOut`, `fromBanner`, `position`(카드 순번, 09-20~), `pin`(맨 위로 올라온 이유: `new` 신규 앞, `none`, 10-27~. `hot`(HOT 1~5위 고정)은 10-29 이후 없음, 그 전 데이터에만 남음), `ageMin`(누른 금액을 마지막으로 확인한 뒤 지난 분, 12-31~. 확인 시각을 모르는 배너 오퍼는 빈 값, 방문자 시계가 틀리면 음수) |
| `brand_impression` | 브랜드 카드 헤더가 1초 이상 보임(세션당 브랜드 한 번, [설계 18](design/18-brand-impression.md)) | `brand`, `position`(카드 순번, 문자열), `pin`(위와 같음, 10-27~), `platforms`, `category`, `hasNew` |
| `banner_click` | 상단, 하단 행사 배너 | `banner`(id), `brand`, `platform`(배달앱 밖 자체 행사는 API가 `own`으로 내려준다, 09-18~), `position`(top/bottom) + `amount`, `brands`(묶음 `a/b/c`), `minOrder`, `soldOut`, `external`(09-17~) |
| `banner_impression` | 그 배너가 화면에 절반 이상 들어옴 | `banner`(id), `brand`, `platform`, `position` |
| `banner_dismiss` | 하단 배너 닫기(오늘 하루) | `banner`(id), `brand`, `platform` |
| `banner_autoplay_toggle` | 배너 우측 하단 멈춤/재생 | `state`(`pause`/`play`) |
| `brand_expand` | 브랜드 카드를 펼침 | `brand`, `category` |
| `brands_retry` | 목록 불러오기 실패 후 재시도 | 없음 |
| `scroll_to_top` | "맨 위로" | 없음 |
| `app_return` | (2026-10-14) 할인 링크나 배너로 배달앱에 갔다가 이 화면으로 돌아옴. 새 탭에서 돌아오면 화면이 다시 보일 때, 같은 탭이면 다시 열릴 때 한 번. 6시간 넘게 떠나 있었으면 안 보낸다 | `brand`, `platform`, `where`(누른 자리), `awayMs`(떠나 있던 시간), `reloaded`(같은 탭으로 다시 열림) |
| `link_fallback` | (2026-10-14) 쿠팡이츠 앱이 4초 안에 안 열려 공유 링크로 넘김(링크 실패 신호) | `platform` |
| `app_open_result` | (2026-10-14, telemetry.js) 배달앱 링크로 이동한 뒤 2.5초 안에 화면이 가려졌는지(앱이 떴는지) 한 번. 쿠팡이츠는 안내 뒤 실제 이동부터 잰다 | `platform`, `scheme`, `opened`, `signal`(hidden/pagehide/timeout), `blurred`, `inApp` |
| `web_vitals` | (2026-10-14, telemetry.js) 페이지가 처음 가려질 때 한 번. 헤드리스(측정 도구)는 안 보낸다 | `lcp`, `inp`, `cls`, `ttfb`(ms, cls는 소수), `inApp` |
| `client_error` | (2026-10-14, telemetry.js) 잡히지 않은 오류, 거부된 Promise, 하이드레이션 복구, 에러 바운더리. 페이지당 5건, 같은 메시지 한 번 | `kind`(error/rejection/recoverable/boundary, 할인 기록 그래프 칸은 chart_load(조각 받기 실패)/chart_render(렌더 오류), #543), `message`(120자), `where`(컴포넌트 스택 첫 줄), `inApp` |

### 조건을 어떻게 고르나 (`from`: `bar` = 펼친 바, `sheet` = 필터 시트)

| 이벤트 | 언제 | 붙는 값 |
|---|---|---|
| `category_change` | 분류 선택 | `category`, `from`(`bar`/`sheet`) |
| `platform_filter_toggle` | 배달앱 켜고 끔 | `platform`, `from`(`bar`/`sheet`) |
| `filter_sheet_open` | 바의 필터 버튼으로 시트 열기(옛 B안 시트, 2026-09-16 A 바에 병합) | 없음 |
| `card_detail_open` | 카드 자세히 보기 바텀시트 열기. 받으러 가기와 공유 버튼 밖을 누르면 열린다(홈 시안 my-brands-v2, 2026-11-09) | `brand`, `platform`, `position`, `where` |
| `quick_filter` | 배너 아래 빠른 필터 줄(09-19~), 오늘 인기 띠(10-14~ `popular_strip`), 상단 HOT 순위(10-16~) | `key`(`minOrder`/`random`/`popular_strip`/`popular_dock`/`popular_dock_toggle`), `dir`, `on`. `popular_dock`: 순위 줄을 눌러 그 카드로 감, `brand`, `position`, `change`, `where`(`rolling` 접힌 한 줄 / `list` 펼친 목록). `popular_dock_toggle`: 펼침과 접힘, `on`, `via`(`button` 오른쪽 단추 / `outside` 바깥 누름, 10-17~) |
| `popular_dock_impression` | 상단 HOT 순위가 보임. 페이지마다 한 번(10-17~) | `brand`(그때 1위), `count`(줄 수). 지금 거른 목록 기준 |
| `report_open` | 상단 바 제보 버튼을 눌러 제보 창을 엶(10-19~, 알림 종 자리) | 없음 |
| `report_tip_shown` | 제보 버튼 말풍선이 보임. 브라우저마다 한 번(`dk_report_tip_seen`) | 없음 |
| `report_tip_closed` | 말풍선을 닫음 | `reason`(`close_button` / `button` 제보 버튼을 눌러 닫힘 / `timeout` 3초 뒤 저절로) |
| `report_sent` | `POST /api/reports`가 성공. 글 내용은 이벤트에 안 싣는다(슬랙과 제보 원장에만) | `type`(`amount` 할인 금액 / `exists` 할인 여부 / `screen` 화면 오류 / `other` 그 외), `platform`(앱 키, 할인 금액·여부일 때만, 없으면 빈 값) |
| `report_failed` | 제보 전송 실패 | `status`(HTTP 상태 또는 오류 이름) |
| `sheet_tab` | 쿠폰 카드 시트의 할인 상세 / 할인 기록 탭(10-17~) | `brand`, `tab`(`detail`/`history`) |
| `filters_apply` | 시트에서 "적용" | `platforms`, `categories`, `sort` |
| `filters_reset` | 초기화 버튼 | 없음 |
| `home_click` | (2026-10-13 버튼째 뺐다. 그 전 기록에만 있다) 바의 홈 버튼 | 없음 |
| `first_guide` | (2026-10-14 안내째 뺐다. 10-12 23:23 ~ 10-14 기록에만 있다. 첫 단계에서 나간 106명 전환 0. 뺄 때 근거로 쓴 "직접 유입 전환 29%→14%"는 집계 방법이 남지 않아 어느 제외 규칙으로도 재현되지 않는다. 다시 센 값은 `docs/metrics/FIRST-GUIDE-20261016.md`) 첫 방문 안내(FirstVisitGuide). 첫 세션 첫 화면에서 한 번 | `action`(view/prev/next/skip/back/done), `step`, `index`, `total`, `arm`. back은 폰의 뒤로 버튼으로 닫은 것 |
| `membership_toggle` | 멤버십 라벨 (아직 미구현 기능) | `platform`, `state:'soon'`, `from` |
| `brand_search_submitted` | 비어 있지 않은 검색어를 엔터나 검색 버튼으로 확정 | `inputLength`, `resultCount`(목록 로드 전에는 생략), `submitMethod`(`enter`/`button`) |

`brand_search_submitted`에는 사용자가 입력한 검색어 원문을 싣지 않는다. 자유 입력에
포함될 수 있는 개인정보는 수집하지 않는다. 검색 사용 여부와 결과 유무를 분석하는 데
필요한 길이와 결과 수만 기록한다.

### 알림 켜기

"알림 켜기"를 누른 사람(`push_prompt_enable_clicked`)은 아래 셋 중 하나로 끝난다. 어느 것도 없으면 결과가 나오기 전에(권한 창을 띄워 둔 채 등) 떠난 것이다.

| 이벤트 | 언제 | 붙는 값 |
|---|---|---|
| `push_subscription_enabled` | 구독이 켜짐 | `source`(`prompt`/`report_sheet`) |
| `push_permission_denied` | 권한 창에서 거절 | `source` |
| `push_enable_failed` | 그 밖의 이유로 안 켜짐(12-31~) | `source`, `reason`(`dismissed` 권한 창을 그냥 닫음 / `ios-install` 아이폰 설치 안내로 넘어감 / `denied` 전에 이미 거절함 / 실패한 단계 `permission`, `key`, `worker`, `subscribe`, `save`), `error`(오류 이름), `status`(HTTP 상태). 오류 문구는 안 싣는다 |

### 담아보기 (지움)

2026-08-25에 끄고 2026-09-29에 웹과 API에서 지웠다. `cart_toggle`, `cart_view_toggle`, `cart_clear`는 더 오지 않는다. 지난 수치는 `docs/metrics/`에 있다.

---

## 모든 이벤트에 함께 실리는 값

### 신원 (개인 식별 아님)

| 필드 | 뜻 | 수명 |
|---|---|---|
| `visitorId` | 브라우저가 만든 난수 (`v_` + 16자리) | localStorage. 지우면 **영구히 끊긴다** |
| `sessionId` | 한 번의 방문 (`s_` + 16자리) | sessionStorage. 탭 닫으면 끝 |
| `visitCount` | 이 브라우저의 누적 방문 회차 | localStorage |

`visitorId`가 PostHog `distinct_id`가 된다. 이름, 연락처, 계정은 받지 않는다.

### 맥락

| 필드 | 뜻 | 주의 |
|---|---|---|
| `variant` | 화면 안. 2026-09-15까지 `a`/`b` 반반, 그 뒤 항상 `a` | 이름을 남기는 이유는 실험 전후를 한 축으로 보기 위해서다 |
| `device` | `mobile` / `desktop` | UA가 아니라 `matchMedia('(hover: hover)')`. **일부 안드로이드 브라우저가 `hover:hover`를 보고해 폰이 desktop으로 잡힌다. 이 값만으로 기기를 가르지 말 것** |
| `form_factor` | `phone` / `desktop` / `tablet` | **서버가 `viewport` 폭으로 붙인다.** 기기를 가를 때는 `device`가 아니라 이 값을 쓴다 |
| `viewport` | `"390x844"` | 개발 트래픽 판정의 핵심 단서 (아래 참고) |
| `referrer` | `direct` / `internal` / `external` | 원본 URL은 안 받는다 |
| `entryFrom` | 주소 `?from=<값>`으로 들어온 유입 경로. 이력서 `resume`, 앱이 만든 공유 링크 `share` (2026-10-31, #221) | **`props`에 실린다.** 소문자, 숫자, `-`, `_`로 20자까지만 받고 나머지는 버린다. 세션 동안 첫 값을 유지하고 다음 세션으로는 안 넘어간다. 이벤트 고유 `props.from`(출처 화면, 이전 값)과는 다른 칸이다 |
| `path` | 경로만 | 쿼리스트링 없음 |
| `eventId` | 이벤트마다 UUID 1개 | 재전송과 이중 경로 중복 제거 키 |
| `ipHash` | 날짜별 솔트로 해시한 IP | **서버가 붙인다.** 하루 지나면 연결 불가 |
| `dev` | 개발 트래픽 표시 | 아래 참고 |

### 지금 걸린 조건 (`props`에 합쳐짐)

링크를 누른 순간 어떤 필터 상태였는지가 A/B의 답이라, 이벤트마다 실린다.

| 키 | 뜻 |
|---|---|
| `fCategory` | 고른 분류 (`all` 또는 `chicken+pizza`) |
| `fPlatforms` | 켜둔 앱 개수 |
| `fSearch` | 검색어가 있었나 |
| `fSort` | 정렬 기준 (`best_desc` 등) |

---

## 개발자 트래픽 구분

**표시는 지우지 않는다. 무엇이 개발 트래픽인지는 나중에 바뀔 수 있는 판단이라, 안 받아버리면 되돌릴 수 없다.**

| 표시 | 판정 | 어디서 |
|---|---|---|
| `dev: true` | `?dev=1`을 연 브라우저 | 수집 시점. 확실하다 |
| (추정) | 세션 안에서 창 폭이 여러 개이고 최대 폭 ≥ 800px | **집계 시점**. `scripts/experiments.py`만 |

### `?dev=1`은 창마다 따로 켜야 한다

`localStorage`라 **브라우저, 프로필, 시크릿창이 각각 별개다.** 폰에서 켰다고 데스크톱이 따라오지 않고, 크롬에서 켰다고 사파리가 따라오지 않는다. 브라우저 데이터를 지우거나 시크릿창을 닫으면 표시도 사라진다.

> 2026-08-20 실측: 방문자 43명 중 **8명(19%)**이 표시 없는 개발 트래픽이었다. 표본이 수십 명일 때 이 비율은 결론을 뒤집는다.

### 추정은 이벤트 하나로 못 한다. 그렇게 하다 368명을 잃었다

예전 규칙은 `device == "desktop" AND 뷰포트 폭 < 400px`이었고, 이벤트 하나만 보고 판정해 수집 시점에 `dev_suspect`를 붙였다. **이 규칙이 안드로이드 폰 사용자 368명을 개발자로 몰아냈다.**

```
걸러낸 무리의 폭 분포   384(3203)  360(1337)  368(133)  320(83)   전부 폰 폭
걸러낸 무리의 전환율    41.9%   (남긴 쪽 33.9%보다 높다)  ← 이게 단서였다
걸러낸 무리의 93%      세션 내내 폭이 하나:  [384]  또는  [360]

진짜 개발자의 폭       [849, 1283]   [1309, 1554, 1745, 1862]   [390, 1280]
```

원인은 `device`가 `matchMedia('(hover: hover)')`라는 것이다. 일부 안드로이드 브라우저가 `hover:hover`를 보고한다.

**지금 규칙**: 한 사람의 세션 전체에서 뷰포트 폭이 여러 개로 나오고 그중 최대가 800px 이상이면 개발자. 창을 조절해 가며 본 흔적이다. 폰은 세션 내내 폭이 하나다.

이 판정은 **한 사람의 이벤트를 전부 모아야** 내릴 수 있다. 그래서 이벤트 하나만 보는 서버 매퍼와 브라우저 SDK에서는 판정하지 않는다. `dev_suspect` 속성은 더 이상 붙지 않는다.

---

## 어디에 쌓이고 어떻게 보나

### 자체 원장: 단일 진실

```
서버  <서버>/delivery-discount-api/data/events.jsonl
형식  한 줄 = 이벤트 하나 (JSONL)
```

```bash
# 집계 (개발 트래픽 제외는 기본값)
python scripts/experiments.py segments

# 직접 볼 때
ssh <서버> "jq -c 'select(.dev != true)' <서버>/delivery-discount-api/data/events.jsonl"
```

### PostHog: 탐색용

```
프로젝트  548055 (us.posthog.com)
```

브라우저에서 조회 API를 부르면 표를 뽑을 수 있다(로그인 세션 사용).

```js
const csrf = document.cookie.split('; ').find(c => c.startsWith('posthog_csrftoken='))?.split('=')[1]
await fetch('/api/projects/548055/query/', {
  method: 'POST',
  headers: { 'Content-Type': 'application/json', 'X-CSRFToken': csrf },
  body: JSON.stringify({ query: { kind: 'HogQLQuery', query: '<HogQL>' } }),
})
```

#### 폰과 데스크톱을 가른 트렌드

`device`로 분해하면 안 된다. 폰 절반이 desktop 칸에 들어간다(2026-09-06
실측: desktop 1720명 중 854명이 폰). `form_factor`로 분해한다.

UI에서: Product analytics → Trends → 이벤트 고르고 **Breakdown by →
Event property → `form_factor`**. 전환을 보려면 이벤트를
`offer_link_click`으로 두고 같은 분해를 건다.

HogQL로 한 번에:

```sql
SELECT toStartOfWeek(timestamp) AS week,
       properties.form_factor    AS ff,
       uniq(properties.distinct_id) AS people
FROM events
WHERE properties.form_factor IS NOT NULL
GROUP BY week, ff
ORDER BY week, ff
```

`form_factor`는 2026-09-06부터 붙는다. 그 전 이벤트에는 없으므로 긴
추세는 원장(`scripts/snapshot.py`)으로 본다. 원장에서는 지난 데이터도
`viewport` 폭으로 소급해 가른다.

PostHog에서는 `?dev=1` 트래픽이 애초에 안 넘어온다. 표시 없는 개발 트래픽은 PostHog 쪽에서 못 거른다. 세션 전체를 봐야 갈리기 때문이다. 그 구분이 필요한 판정은 원장으로 낸다.

#### 이력서 유입 조회 (`entryFrom`)

이력서 링크는 `?from=resume`으로 쓴다. 들어온 방문의 모든 이벤트 `props.entryFrom`에 `resume`이 실린다(`web/src/analytics-context.js` `getEntryFrom`). 이벤트 속성 이름이 `from`이 아닌 이유는 `props.from`을 이미 여러 이벤트가 출처 화면 뜻(`menu-bar`, `sheet`)으로 쓰기 때문이다. `from`으로 가르면 두 값이 한 칸에 섞인다.

UI에서: Product analytics → Trends → 이벤트 `$pageview`, 필터 **Event property `entryFrom` = `resume`**, `bot` is not set, 집계 **Unique users**(`visitorId`가 `distinct_id`). 공유 유입과 함께 보려면 필터 대신 **Breakdown by → `entryFrom`**.

HogQL로 한 번에:

```sql
SELECT properties.entryFrom              AS entry_from,
       uniq(distinct_id)                 AS visitors,
       uniq(properties.source_session_id) AS sessions
FROM events
WHERE event = '$pageview'
  AND properties.entryFrom IS NOT NULL
  AND properties.bot IS NULL
GROUP BY entry_from
```

원장에서는:

```bash
ssh <서버> "jq -r 'select(.dev != true and .event == \"page_view\" and .props.entryFrom == \"resume\") | .visitorId' <서버>/delivery-discount-api/data/events.jsonl | sort -u | wc -l"
```

- 재방문은 새 세션이라 안 센다. 같은 사람이 이력서 링크를 두 번 열면 세션 둘, 방문자 하나다.
- `dev` 이벤트(프리뷰, localhost, `?dev=1`)는 PostHog로 안 가고 원장에만 남는다.
- 값 정하기: 채널을 나누려면 `resume-gh`처럼 값만 늘린다. 모양 규칙(소문자, 숫자, `-`, `_`, 20자)을 벗어나면 통째로 버려진다.
- GA4는 `from`을 읽지 않는다. 쿼리가 `page_location`에 실려 오므로 필요하면 거기서 본다.
- 홈 캐시 키에서는 `from`을 뗀다(`web/middleware.js`). 브라우저 주소는 그대로라 위 값은 그대로 읽힌다.

---

## 왜 둘인가

같은 이벤트가 **두 경로로** PostHog에 갈 수 있다. 같은 `eventId`를 `$insert_id`로 쓰므로 하나로 합쳐진다.

> **2026-08-21 13:18(KST)부터 서버 릴레이는 켜져 있다**
> (`DISCOUNT_POSTHOG_ENABLED=true`).
>
> 그 전에 잠시 꺼 뒀던 이유는 같은 방문이 두 번 찍혀서였다. SDK 자동
> pageview가 우리 `eventId`를 모르는 별개 id로 쏘고 있었다. 우리가 만든
> 이벤트끼리는 같은 `eventId`를 `$insert_id`로 써서 합쳐지지만, SDK가
> 스스로 쏘는 것은 그 규칙에 안 걸린다. 자동 발사를 끄면서
> (`capture_pageview: false`) 원인이 사라져 다시 켰다.
>
> 켜 두는 값어치: 광고 차단기와 DNT로 클라이언트가 막힌 방문자도 회수된다
> (실측 10% 안팎, `scripts/coverage_snapshot.sh`).

| 경로 | 얻는 것 | 못 보는 것 |
|---|---|---|
| 클라이언트 SDK | Web Vitals, 기기와 브라우저 속성 | 광고 차단기를 쓰는 방문자 |
| 서버 릴레이 | 차단기와 무관하게 도착 | 브라우저 정보 |

차단기를 쓰면 클라이언트 경로가 통째로 막힌다. 서버가 살아 있으면 그 방문자 이벤트도 남는다.

**자체 원장은 항상 전량을 받는다.** 같은 오리진이라 차단기에 안 막힌다. 그래서 판정을 원장으로 한다.

---

## 우리가 못 보는 사람들

**DNT/GPC를 켜면 네 경로 모두 아무것도 안 보낸다.** 자체 API, PostHog, GA4, Vercel Analytics 전부다. 광고 차단기도 `/api/events`를 막는다.

그 규모는 잴 수 있다. 화면을 그리려면 `/api/brands`를 반드시 부르는데 거기엔 게이트가 없다.

```
브랜드는 불렀는데 이벤트는 한 건도 안 보낸 IP  =  누락 추정
```

2026-08-07~21 실측: 하루 **4~17%**, 평균 **10% 안팎**이 그렇게 빠진다.

nginx 로그는 14일 뒤 사라지므로(`logrotate rotate 14`) 매일 새벽 집계만 뽑아 원장에 남긴다.

```
서버      <서버>/coverage_snapshot.sh   (크론 매일 01:05)
원장      data/coverage.jsonl
소스      scripts/coverage_snapshot.sh
```

```bash
ssh <서버> "cat <서버>/delivery-discount-api/data/coverage.jsonl"
```

**자릿수만 보는 값이다.** IP 기준이라 같은 와이파이는 뭉치고, 모바일은 흩어지고, 봇도 섞인다. "우리 통계가 실제의 대략 90%를 보고 있다" 정도로 읽는다.

전환율이나 A/B 비율을 볼 때 분모가 실제보다 작다는 뜻이라, **비율은 조금 부풀려져 있다.** 두 갈래에 같은 비율로 빠지므로 A/B 비교 자체는 성립한다.

## 안 모으는 것

의도적으로 받지 않는다. 없다고 버그가 아니다.

- 원본 IP (날짜별 해시만)
- User-Agent 문자열 (`device` 두 값으로 대체)
- 유입 URL 원문 (`direct`/`internal`/`external`만)
- 쿼리스트링, 검색어 원문 (`fSearch`는 있었나만)
- 이름, 이메일, 계정. 로그인 기능 자체가 없다
- 세션 리플레이 (끔)
- `autocapture` (끔. 명시적 이벤트와 중복되므로)

**DNT/GPC를 켜면 아무것도 안 보낸다.** 자체 API, PostHog, GA4, Vercel Analytics 전부.

---

# 상세

## A/B 갈래 (종료)

2026-09-09~14 상단 바 두 안을 반반으로 돌렸다(`visitorId` FNV-1a 해시, `src/variant.js`).

```
A  앱 버튼 + 분류 캐러셀을 전부 펼침        (TopBarA.jsx)          ← 확정
B  검색 중심 바 + 분류 메뉴바 + 바텀시트     (MenuBar, FilterSheet)  ← 2026-09-15 삭제
```

결론은 2026-09-14 인수인계 기록 4절에 있었다(tracker 저장소 git 이력). 시트에 감추면 조건이 걸려 있다는 사실 자체를
못 보고, 펼쳐두면 그 자리에서 푼다. `uiVariant`는 상수 `'a'`가 됐고 `?variant=`와
`VITE_UI_VARIANT` 강제는 없어졌다. 이벤트의 `variant` 속성과 CSS의
`[data-variant="a"]` 접두는 남긴다. 실험 전후를 한 축으로 보고, 바 규칙의
우선순위를 안 흔들기 위해서다. 새 실험을 열려면 그때 배정 규칙을 다시 쓴다.

## 수집 경로 상세

### 1. 브라우저 → 자체 API

```
analytics.js  track() → 메모리 큐 → 3초마다 또는 10건마다 flush
              페이지 이탈 시 sendBeacon (실패하면 fetch 폴백)
POST /api/events   배열, text/plain도 받음 (sendBeacon이 preflight 못 해서)
```

서버가 받으면서 하는 일:

| 처리 | 값 |
|---|---|
| 허용 목록 대조 | 모르는 이름은 버림 |
| 배치 상한 | 20건 (초과분 버림) |
| 문자열 상한 | 120자 (자름) |
| props 개수 | 6개 |
| `variant` 검사 | `[a-z0-9_-]{1,16}` 아니면 `null` |
| IP 해시 | SHA-256(IP + 그날 날짜 + 프로세스 기동 시 만든 난수 솔트) |
| 시각 | 서버 수신 시각을 `ts`로 (클라이언트 `clientTs`는 따로 보관) |

### 2. 서버 → PostHog (릴레이)

```
events.jsonl 기록 후 → outbox(파일) → worker가 /batch/로 전송
DISCOUNT_POSTHOG_ENABLED=true
```

- `dev: true`인 이벤트는 **안 보낸다** (`PostHogEventMapper:25`)
- `visitorId` 없으면 안 보낸다 (`distinct_id`를 못 만듦)
- 변환: `page_view` → `$pageview`, `visitorId` → `distinct_id`, `eventId` → `$insert_id`
- 실패는 재시도, 계속 실패하면 `dead-letter/`

### 3. 브라우저 → API 도메인 프록시 → PostHog

```
VITE_POSTHOG_KEY / VITE_POSTHOG_HOST 가 있어야 동작
없으면 지연 import가 통째로 제거된다 (번들에 posthog 청크가 안 생김)
```

- 전송 주소는 환경별 API 도메인의 `/ph/batch/`다. 프록시는 원장과 outbox를 거치지 않는다.
- SDK `before_send`로 전달받은 이벤트를 제한된 메모리 대기열이 전송한다. 내부 SDK 재시도는 사용하지 않는다.
- 최초 전송 후 재시도 최대 2회. 차단 또는 소진 시 5분 중단 후 한 요청으로 복구를 확인한다.
- 최대 100건, 보관 10분, 배치 20건 및 48KiB. 중단 중 새 이벤트는 폐기한다.
- DNT/GPC면 SDK를 **아예 안 부른다**
- `?dev=1`이면 제품 이벤트를 안 보낸다 (연결 진단만 예외)
- `autocapture` 끔, 세션 리플레이 끔, Web Vitals 켬
- `person_profiles: 'always'`. 서버 릴레이와 방침을 맞춘 값이다. 한쪽만 `'never'`면 어느 쪽이 먼저 닿느냐에 따라 프로필이 생겼다 말았다 해서 리텐션이 들쭉날쭉해진다

## 알려진 함정

| 증상 | 원인 | 확인 |
|---|---|---|
| 새 이벤트가 안 쌓인다 | `ALLOWED_EVENTS`에 없음 | `npm run test:event-contract` |
| PostHog에 `web` 출처가 0건 | 키 없음 또는 DNT | 번들에 posthog 청크 있는지, `navigator.doNotTrack` |
| 내 클릭이 실데이터에 섞임 | 그 창에 `?dev=1` 안 켬 | `localStorage.dk_dev` |
| PostHog와 원장 숫자가 다름 | 개발 트래픽 제외 범위가 다르다 | 원장을 믿는다 |
| 리텐션이 끊김 | `person_profiles` 방침이 두 경로에서 갈림 | `posthog.js` 설정 |
| 갈래 차이가 두 배로 보임 | 1인당 총합을 봤다. 소수가 많이 눌러 부푼다 | `experiments.py compare`의 전환율 |
| 모바일 사용자가 통계에서 사라짐 | `device`만 보고 걸렀다. 폰이 desktop으로 잡힌다 | `compare --by width` |

## 지표를 볼 때 지켜야 할 것

### 총합이 아니라 전환율을 본다

"1인당 링크이동"(총합 ÷ 사람 수)은 소수가 많이 누르면 통째로 부푼다.

```
2026-08-24 실측
  1인당      a 0.37   b 0.74     b가 두 배로 보인다
  전환율     a 18.7%  b 18.1%    차이 없음 (p=0.89)
  중앙값     a 1회    b 1회
  최다 1명   a 15회   b 43회     ← b 총 클릭 115회 중 43회가 한 사람
```

`experiments.py`는 방문자 단위로만 센다. 한 사람이 몇 번 누르든 1이다.
신뢰구간(Wilson)과 z검정을 같이 내므로 "차이가 있어 보인다"와 "차이가
있다"를 구분할 수 있다.

### 방문자 급증은 배포와 무관하다

홍보로 들어온 트래픽이라 릴리스 평가에 쓸 수 없다. 07-31(671명, 커밋
26건)만 보면 릴리스 효과처럼 읽히지만 08-18(396명, 커밋 1건)과
08-24(200명, 커밋 0건)가 그 해석을 깬다.

**릴리스를 재려면 방문자로 나눈 지표를 본다.**

### 신규와 재방문을 갈라 본다

UI를 바꾸면 **재방문자만** 흔들린다. 재방문자는 이전 화면에 익숙해서
위치가 바뀌면 못 찾고, 신규는 비교 대상이 없어 영향이 없다. 그래서
전후 비교는 항상 갈라서 낸다.

```bash
python scripts/experiments.py compare --by period:2026-08-19 --only returning
python scripts/experiments.py paths --only returning
```

합쳐서 보면 "전환율이 떨어졌다"로만 보이고 어느 쪽이 무엇에 반응했는지가
안 드러난다.

### 전후 비교 전에 그 사이에 지표가 바뀌지 않았나 본다

**갈라 보는 것만으로는 부족하다.** 2026-08-19 개편(배너 도입 + 상단
바와 필터 시트 재구성)을 이렇게 읽었다가 틀렸다.

```
전환 = offer_link_click만
           08-10~18       08-19~24      검정
재방문     34.8%          18.0%         z=-5.28  "재방문자 반토막"
```

**틀렸다.** 그 개편이 `banner_click`을 새로 만들었다. 배너도 앱으로
나가는 외부 링크인데, 그 이벤트는 08-19 전에 구조적으로 0이다. 옛
정의로는 개편 이후가 무조건 낮게 나온다.

```
전환 = offer_link_click | banner_click
재방문     34.5%          34.7%         z=0.07  판정 불가
```

**총 유출은 안 줄었다. 오퍼 칩에서 배너로 옮겨간 것이다.**

> 전후 비교에서 지표를 고를 때 **"그 사이에 이 지표의 분자나 분모를
> 바꾼 배포가 있었나"**를 먼저 확인한다. 있으면 그 배포 이후에도 뜻이
> 같은 지표로 다시 정의한다.

`--goal`이 이벤트 하나만 받으므로, 이런 경우는 지금 손으로 합쳐 센다.

## 실험을 세우고 검증하는 법

`scripts/experiments.py` 하나로 다 한다. 원장을 방문자 단위로 접어
집단을 나누고, 전환율과 신뢰구간과 z검정을 낸다.

### 시작 전: 표본이 되는지 먼저 본다

```bash
python scripts/experiments.py power --baseline 0.34
```
```
기준 전환율 33.3%, 상대 개선 목표별 갈래당 필요 인원 (검정력 80%)
  +   5%  →  12,730명       ← 이 규모는 못 모은다
  +  10%  →   3,218명
  +  15%  →   1,445명
  +  20%  →     821명
  +  30%  →     371명       ← 현실적인 하한
```

**지금 트래픽(하루 60~250명)으로는 상대 30% 이상 차이만 잡힌다.**
그보다 작은 개선을 A/B로 증명하려 들면 몇 달이 걸린다. 작은 변화는
A/B 대신 퍼널의 어느 단계가 새는지로 판단한다.

### 갈래를 가르는 축

| `--by` | 나누는 기준 | 쓰는 곳 |
|---|---|---|
| `variant` | `a` / `b` | 2026-09-15까지의 A/B. 그 뒤 데이터는 전부 `a` |
| `returning` | 재방문 / 신규 | UI 개편의 영향 (재방문자만 흔들린다) |
| `width` | 최소 뷰포트 폭 | 기기 구분. `device`보다 믿을 만하다 |
| `referrer` | direct / external / internal | 유입 경로 |
| `period:YYYY-MM-DD` | 그 날 전/후 **첫 유입** | 배포 전후 코호트 |

`--only returning|new`, `--since`, `--until`로 모수를 더 좁힌다.

### 무엇을 전환으로 볼지 바꾼다

`--goal`은 아무 이벤트나 받는다. 링크 이동 말고 다른 것을 재고 싶을 때:

```bash
python scripts/experiments.py compare --by variant --goal banner_click
python scripts/experiments.py compare --by variant --goal cart_toggle
```

### 어디서 새는지 본다: 퍼널보다 경로가 먼저다

**퍼널은 단계를 미리 정해야 한다. 그 단계가 실제 경로가 아니면 없는
이탈이 만들어진다.** 먼저 사람들이 실제로 무엇을 하는지 본다.

```bash
python scripts/experiments.py paths
```
```
첫 3동작 (연속 중복 접음, 세션 4933개)
경로                                       수   비중   그중 전환
  (아무것도 안 함)                          2867  58.1%      0   ← 진짜 이탈
  offer_link_click                        647  13.1%    647   ← 곧바로 링크
  category_change                         228   4.6%      0
  brand_expand                            116   2.4%      0
  category_change > offer_link_click       97   2.0%     97
  brand_expand > offer_link_click          49   1.0%     49
  offer_link_click > brand_expand          41   0.8%     41   ← 펼침이 링크 뒤
```

여기서 읽히는 것: **세션의 58%가 아무 동작도 없이 나간다.** 그리고 전환한
세션 대부분은 필터도 펼침도 안 거치고 곧장 링크로 간다. `brand_expand`는
링크 앞보다 뒤에 오는 경우도 많다. 전 단계가 아니라 사후 확인 행동이다.

경로를 확인한 다음에야 퍼널이 뜻을 갖는다.

```bash
python scripts/experiments.py funnel --steps brand_expand,offer_link_click
```

단계는 **시각순으로** 센다. 앞 단계를 밟은 지점 뒤에서만 다음 단계를 찾는다.
범위는 기본이 세션이다(`--scope visitor`로 넓힐 수 있다).

> 순서를 안 보면 흐름이 아니라 교집합이 된다. 같은 네 단계로 재 보면
> 마지막 단계가 **139명(순서 무시) / 81명(시각순) / 44명(같은 세션)**으로
> 갈렸다. 링크를 먼저 누르고 나중에 분류를 바꾼 사람이 통과하고 있었다.

### 어떤 브랜드, 배너가 먹혔나

```bash
python scripts/experiments.py top --event offer_link_click --prop brand
python scripts/experiments.py top --event banner_click --prop banner
python scripts/experiments.py top --event banner_click --prop position
python scripts/experiments.py top --event category_change --prop category
```

`props`에 실린 키는 위 "지금 걸린 조건" 표와 이벤트별 값 전부 쓸 수 있다.

### 판정을 믿기 전에

1. **`audit`를 먼저 본다.** 개발 트래픽 판정이 사람을 잡아먹고 있지 않은지.
   걸러낸 무리의 전환율이 남긴 쪽보다 **높으면** 규칙이 틀린 것이다.
2. **`p >= 0.05`는 "차이 없음"이 아니라 "모른다"다.** 그럴 때 도구가
   필요한 표본 수를 같이 알려준다.
3. **여러 축을 훑다 보면 하나는 우연히 유의해진다.** `segments`로 여섯
   개를 보면 그중 하나가 p<0.05인 것은 정상이다. 미리 정한 가설만 판정에
   쓰고 나머지는 다음 실험의 후보로 남긴다.

## 관련 문서

- [api/docs/traffic-analytics.md](../api/docs/traffic-analytics.md): 서버 수집과 릴레이 계약
- [web/README.md](../web/README.md): 프론트 계측과 개인정보 고지
- [api/docs/decisions/ADR-005](../api/docs/decisions/ADR-005-first-party-analytics.md): 자체 수집을 둔 배경

**할인 원장(`log.jsonl`)은 별개 데이터다.** 브랜드와 오퍼 수집 명세는 tracker 쪽 문서를 본다.
