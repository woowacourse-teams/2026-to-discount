# 557. 공개 개요 페이지 수치를 매시 집계에서 읽기

이슈: [#557](https://github.com/woowacourse-teams/2026-to-discount/issues/557)

## 결론

- `web/public/overview/index.html`의 성과 수치와 그래프 두 개를 공개 집계(`https://bebeggars.duckdns.org/ops/public-metrics.json`의 `overview`)로 채운다.
- 계산은 새 정적 스크립트 `web/public/overview/live.js`의 순수 함수 `overviewView(o)` 하나가 한다. 이 함수는 DOM을 만지지 않고 "칸 이름 → 글자/숫자"와 그래프 자료를 돌려준다. 시험은 이 함수를 `node:test`에서 `vm`으로 불러 검사한다(jsdom 없음, 새 라이브러리 없음).
- 전부 아니면 없음: `overviewView`가 모든 칸을 다 만들고 검증을 통과해야만 DOM에 쓴다. 하나라도 빠지거나 숫자가 아니면 예외를 던지고 HTML에 적힌 값과 지금 그래프를 그대로 둔다.
- 그래프는 지금처럼 HTML 안의 고정 자료로 먼저 그린다. 새 자료가 오면 SVG를 비우고 다시 그린다. 실패 시 화면 변화 없음.

## 전파 묶음

`docs/CHANGE-PROPAGATION.md`에 `public/overview`나 공개 집계를 포함한 묶음이 없다(검색어 `overview`, `public/`, `about` 0건). 집계 칸의 형태는 nn98/beggars-ops PR #206이 정한다. 이 설계는 이슈 본문의 예시 응답을 계약으로 삼고, 그 예시를 시험 고정 자료(`web/src/fixtures/public-metrics-overview.json`)로 둔다. 칸 이름이 바뀌면 이 고정 자료와 시험이 먼저 깨지지 않는다는 점은 남는 위험이다(아래 "남는 위험").

## 읽는 칸과 채우는 자리

HTML에 `data-ov="<칸 이름>"`를 붙인다. 문구와 배치는 바꾸지 않고, 바뀌는 숫자와 날짜 조각만 `<span data-ov>`로 감싼다. `data-count`가 있는 칸은 숫자 세기 대상이다.

| 칸 이름 | 자리 | 값 |
| --- | --- | --- |
| `visitors` (3곳: 첫 화면, 성과 첫 카드, 흐름 첫 칸) | `data-count` | `visitors` |
| `asOf` (3곳: 첫 화면 기간, GA4 카드 기간, 흐름 아래 설명 기간) | 글자 | 첫 화면과 설명은 `YYYY-MM-DD`, 카드는 `MM-DD` |
| `weeks` | 첫 화면 띠 "N주" | 2026-07-26부터 `asOf`까지 지난 온전한 주: `floor((asOf - 2026-07-26) / 7일)` (12-22 → 21, 12-24 → 21) |
| `activeUsers` | 누적 활성 사용자 | `activeUsers` |
| `retention.active`, `retention.activeUsers`, `retention.all` | W+2 카드 | 숫자(소수 1자리), 대상 인원, "일반 N%" |
| `dau.users`, `dau.day`, `dau.posthog` | 최대 DAU | 인원, `MM-DD`, PostHog 인원 |
| `wau.users`, `wau.week`, `wau.posthog` | 최대 WAU | 인원, `MM-DD 주`, PostHog 인원 |
| `mau.users`, `mau.month`, `mau.posthog` | 최대 MAU | 인원, `N월`, PostHog 인원 |
| `core.users`, `core.clickShare` | 핵심 단골 | 인원, "전체 클릭의 N%" |
| `funnel.*` | 방문에서 재방문까지 | 아래 계산 |

- DAU 설명의 "카페 공유일"은 그 날짜에 묶인 기록이다. `dau.day`가 `2026-09-11`일 때만 남기고, 다르면 날짜만 쓴다.
- 기준 시점 기록(스프린트 도달률, 앱 수별 표, 앱별 반응, 설문, 가설, 커밋 수, "방문자 중 할인 클릭 36.4%", "7일 안 재방문 79%")은 건드리지 않는다.

### 흐름 계산

소수 1자리 반올림, 배수는 소수 1자리.

- 클릭 비율 = `clicked / visitors` (예시 30.2%)
- 클릭 뒤 재방문 비율 = `clickedReturned / clicked` (42.9%)
- 전체 재방문 비율 = `returned / visitors` (21.3%)
- 배수 = 클릭 뒤 재방문 비율 ÷ 전체 재방문 비율 (2.0배). 반올림 전 값으로 나눈다.
- `funnel.visitors`는 흐름 첫 칸에 쓴다(`visitors`와 같으리라 가정하지 않는다).
- `ol.flow`의 `aria-label`은 같은 값으로 다시 만든다.

## 숫자 세기

- `count(n)`이 시작 때 잡은 `to`를 쓰지 않고, 매 프레임과 1.3초 끝값 타이머에서 `n.dataset.count`를 다시 읽는다. 그래야 늦게 온 값을 끝값 타이머가 옛 값으로 덮지 않는다.
- 새 값을 쓸 때: `dataset.count`를 바꾼다. 세기가 끝났거나 진행 중인 칸(`n.dataset.counted` 표식)은 `textContent`를 새 값으로 바로 바꾼다. 0부터 다시 세지 않는다. 아직 화면에 안 들어온 칸은 들어올 때 새 값으로 센다.

## 그래프

`drawCum(svg, points, opts)`, `drawWeekly(svg, rows, opts)`로 지금 코드를 함수로 뺀다. 첫 그리기는 HTML 안 고정 자료(지금 값 그대로), 성공 시 `svg.replaceChildren()` 뒤 새 자료로 다시 그린다. 이미 `.seen`이면 선 길이 변수(`--len`)를 다시 잡는다.

- **누적:** 점은 `cumulative`의 주마다. 점의 x는 주의 마지막 날(시작일 + 6일), 마지막 점은 `asOf`를 넘지 않게 하고, x축은 칸 순서가 아니라 날짜 비례다(2026-12-24 이슈 댓글). x 눈금 글자는 `MM-DD`, 글자가 겹치지 않게 `ceil(n / 6)` 칸마다. 점 위 값은 첫 점, 마지막 점, 눈금 칸.
  - 눈금 최댓값 = `ceil(최댓값 × 1.05 / 1000) × 1000`, 격자는 0부터 5,000 간격으로 최댓값 아래까지.
  - 돌파 표시(5천 09-12, 1만 10-12, 1만 5천 12-06)는 날짜 고정이다. x 위치는 첫 점과 마지막 점 날짜 사이에서 날짜 비례로 구한다. 자료 범위 밖이면 그리지 않는다.
  - 범례 글자는 성공 시 "주 단위, PostHog, 봇 제외. 마지막 주는 {asOf}까지 잠정"으로 바꾸고, 마지막 점 이름에 `*`를 붙인다. `aria-label`도 첫 주, 마지막 주, 마지막 값으로 다시 쓴다.
- **주별:** `weekly` 전부를 막대로. 마지막 주는 끝나지 않은 주라 이름에 `*`, 툴팁에 "잠정".
  - 눈금 최댓값 = `ceil(방문자 최댓값 × 1.1 / 500) × 500`, 격자 1,000 간격.
  - 값 글자는 방문자 최댓값 막대와 활성 최댓값 막대에만(지금의 2,212와 718 하드코딩을 최댓값 계산으로).
  - `aria-label`은 "{첫 주} 주부터 {마지막 주} 주까지 N주, 방문자 최다 …(MM-DD 주), 활성 사용자 최다 …"로 다시 쓴다.

## 불러오기와 실패

- `fetch(URL, { signal })`, `AbortController`로 5초에 끊는다. 비-2xx, JSON 파싱 실패, `overview` 없음, 검증 실패, 시간 초과는 모두 같은 길: 아무것도 쓰지 않음. 콘솔에 `console.warn` 한 줄만.
- 검증(`overviewView` 안): 위 표의 모든 숫자가 유한수, `asOf`·`day`·`week`가 `YYYY-MM-DD`, `month`가 `YYYY-MM`, `cumulative`와 `weekly`가 2행 이상이고 각 행 길이(2, 3)와 숫자. `visitors > 0`, `clicked > 0`(0으로 나누기 방지).
- `overviewView`가 돌려준 칸 이름 집합과 HTML의 `data-ov` 집합이 다르면 쓰지 않는다(HTML 쪽 칸을 지웠는데 계산은 남는 반쪽 상태 방지).
- 스크립트는 `<script src="/overview/live.js">`로 본문 스크립트 앞에 넣는다. `live.js`는 `globalThis.overviewView`와 `globalThis.OVERVIEW_URL`만 내놓는다. 붙이는 코드는 `index.html` 본문 스크립트에 둔다.
- Vercel 쪽: `vercel.json`의 `/overview` 제외 규칙이 `live.js`도 정적으로 내주는지 구현자가 프리뷰에서 확인한다. CSP 헤더가 있으면 `connect-src`에 집계 출처를 더해야 한다(구현 때 `vercel.json` 확인).

## 시험 (`web/src/overviewLive.test.js`, `node:test`)

1. 고정 자료(이슈 예시)를 `overviewView`에 넣으면 표의 모든 칸이 기대 값이다. 예: `weeks` 21, 흐름 30.2% / 42.9% / 21.3% / 2.0배, `asOf` 표시 `2026-12-24`.
2. 돌려준 칸 이름 집합이 `index.html`의 `data-ov` 집합과 같다(HTML을 문자열로 읽어 정규식으로 모음).
3. `overview` 없음, 칸 하나 빠짐, 숫자 자리에 문자열, `cumulative` 1행 → 예외(즉, 아무것도 안 바뀜).
4. `index.html`의 `data-ov` 칸 안 초기 글자가 지금 적힌 값(15,393, 12,523, 21 등)이다. 실패 시 남는 값을 시험으로 고정.
5. 누적 그래프 눈금 최댓값, 점 x(주의 마지막 날, 마지막은 `asOf`), 돌파 표시 x(날짜 비례)가 기대 값이다. 그래프 자료 계산도 `overviewView` 안에서 순수하게 한다.
6. 붙이는 코드가 5초 시간 제한(`5000`)과 `AbortController`를 쓴다(정규식 검사, `aboutPage.test.js` 방식).

DOM 적용과 세기 효과는 프리뷰에서 눈으로 본다: 정상 응답, 집계 주소를 막은 상태(개발자 도구 요청 차단), 느린 연결(세기 중 값 교체), 360px.

## 하지 않는 것

- 기준 시점 기록 칸, 새 라이브러리, 빌드 단계.
- 서버나 집계 쪽 변경(beggars-ops 몫).

## 남는 위험

- **`overview` 칸 이름은 beggars-ops PR #206 배포 전이라 확인하지 못함.** 예시와 다르면 검증이 실패해 적힌 값이 남는다(틀린 값은 안 나옴). 배포 뒤 실제 응답으로 프리뷰를 한 번 본다.
- 집계가 멈춰 `asOf`가 오래돼도 페이지는 그 값을 보인다. 날짜가 같이 보이므로 받아들인다.
- 범례 문구 "반달 단위 → 주 단위"는 이슈의 "문구 바꾸지 않음"의 예외다. 자료 단위가 바뀌어 옛 문구가 틀리게 되므로 바꾼다.

## 끝 조건

- 위 시험과 `web` 시험, 빌드 통과.
- 프리뷰를 사용자가 보고 승인한 뒤 운영 병합.

## 변경 이력

- 2026-12-24 (이슈 댓글, 설계 검토): 누적 그래프 점의 x를 주의 마지막 날(시작일 + 6일)로 하고 마지막 점은 `asOf`를 넘지 않게 했다. x축은 날짜 비례, 시험 5번 기대 값도 맞췄다. 눈금 글자와 툴팁은 주 시작일 그대로다. 구현 끝에 실제 응답으로 확인하기로 했는데, 구현 시점(2026-12-24)의 응답에는 `overview` 칸이 아직 없어 미확인이다(응답에 `asOf`, `activeUsers`, `maxDau`, `maxWau`만 있었다).
- 2026-12-24 (구현 중 바로잡음): 흐름 계산 예시 30.2%, 42.9%는 옛 값(4,645명 / 15,393명)으로 낸 숫자였다. 이슈 예시 응답으로는 30.1%, 43.0%, 21.3%, 2.0배이고 시험이 이 값을 박는다. 흐름 첫 칸은 표의 `visitors`가 아니라 본문대로 `funnel.visitors`를 쓴다. `visitors`는 첫 화면과 성과 카드 두 곳이다.
