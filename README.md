<div align="center">

<img src="web/public/og-image.png" width="640" alt="SaveEats">

### SaveEats, 배달앱 할인 정보 서비스

배달앱 4사(배달의민족, 쿠팡이츠, 요기요, 땡겨요) 브랜드 할인 종합/비교/제공.

<img src="web/public/platform-icons/baemin.png" width="28" alt="배달의민족"> <img src="web/public/platform-icons/coupangeats.png" width="28" alt="쿠팡이츠"> <img src="web/public/platform-icons/yogiyo.png" width="28" alt="요기요"> <img src="web/public/platform-icons/ddangyo.png" width="28" alt="땡겨요">

[![서비스](https://img.shields.io/badge/서비스-바로가기-ff6b00?style=for-the-badge)](https://beggars-five.vercel.app)

[![소개](https://img.shields.io/badge/서비스_소개-about-555?style=flat)](https://beggars-five.vercel.app/about)
[![개요](https://img.shields.io/badge/프로젝트_개요-overview-555?style=flat)](https://beggars-five.vercel.app/overview/)
[![통계](https://img.shields.io/badge/할인_통계-insight-555?style=flat)](https://beggars-five.vercel.app/insight)
[![개인정보](https://img.shields.io/badge/개인정보처리방침-privacy-555?style=flat)](https://beggars-five.vercel.app/privacy)

| 누적 활성 사용자 | 최대 DAU / WAU | A/B 링크 클릭률 / 7일 재방문 | API 응답 |
|:---:|:---:|:---:|:---:|
| **12,174명** | **947 / 1,819** | **+17% / +12%** | **1.9초 → 16ms** |

</div>

## 목차

1. [오버뷰](#오버뷰)
2. [성과](#성과)
3. [배경과 결정](#배경과-결정)
4. [실험과 검증](#실험과-검증)
5. [트러블슈팅](#트러블슈팅)
6. [기타 상세](#기타-상세)
7. [실행 방법](#실행-방법)

## 오버뷰

배달앱 4사(배달의민족, 쿠팡이츠, 요기요, 땡겨요)의 프랜차이즈 브랜드 할인과 쿠폰을 매일 모아 실제로 받는 금액으로 비교합니다. 공개 API가 없는 앱 화면을 실제 폰에서 읽어 예약 수집하고, 서버 1대로 안정적으로 운영합니다. 2026-12-06 기준 107개 브랜드의 할인을 보여 줍니다.

배달앱마다 분산된 할인 정보를 탐색하기 번거롭다는 페인포인트를 정의하고, 배달앱 4사(배달의민족, 쿠팡이츠, 요기요, 땡겨요) 할인 정보를 종합해 제공했습니다. 할인 정책을 도메인 모델로 추상화하고, 조건 확인 및 혜택 수령 과정을 단축해 누적 활성 사용자 12,174, 최대 DAU 947, 최대 WAU 1,819를 달성했습니다.

| 기간 | 팀 | 구성 |
|---|---|---|
| 2026. 07 ~ 운영 중 | 3인, 우아한테크코스 8기 팀 오늘의 할인 | 수집기(비공개) → [`api/`](api/) → [`web/`](web/) |

| 브랜드별 최대 할인 | 멤버십별 차이 | 조건 비교 | 필터 | 실시간 인기 |
|:---:|:---:|:---:|:---:|:---:|
| <img src="web/public/about/hero.jpg" width="150" alt="브랜드 카드"> | <img src="web/public/about/diff-wow.jpg" width="150" alt="쿠팡이츠 멤버십 화면"> | <img src="web/public/about/sheet.jpg" width="150" alt="브랜드 상세 시트"> | <img src="web/public/about/filter.jpg" width="150" alt="필터 화면"> | <img src="web/public/about/hot.jpg" width="150" alt="인기 브랜드 순위"> |

<details>
<summary>주요 기능</summary>

- 4개 앱 브랜드 할인을 실제 받는 금액으로 비교
- 할인금액 높은순, 최소주문금액 낮은순, 인기순, 최신순 정렬
- 한정, 랜덤, 현장결제와 업종별 카테고리
- 멤버십 배지(배민클럽, 쿠팡와우, 요기패스)와 멤버십 전용 쿠폰 구분
- 오픈 시각, 선착순 표시
- 실시간 인기 순위(HOT)
- 브랜드, 메뉴, 카테고리 검색
- 브랜드 상세: 할인 조건 원문과 앱별 할인 기록, 공유
- 잘못된 정보 제보와 운영자 답변 확인
- 네이버페이 현장결제 채널 배지
- 브랜드별 할인 기록 그래프(앱별 곡선 겹침, 기간 선택)
- 할인 통계(/insight): 앱별 할인 브랜드 수, 할인액 중앙값, 최대 할인, 할인 합계, 한정 할인 수, 지난 7일 오른 할인과 내린 할인, 브랜드별 이번 주 최고 할인

</details>

화면 변천: [docs/screen-history](docs/screen-history/README.md)

## 성과

| 지표 | 값 | 기준 |
|---|---|---|
| 누적 활성 사용자 | **12,174명** | 2026-12 |
| 누적 고유 방문자 | **14,895명** | 2026-12-04, 운영 콘솔 |
| 최대 DAU / 최대 WAU | **947 / 1,819** | GA4 |
| 할인을 골라 배달앱으로 이동 | **10명 중 3명** | [개요 페이지](https://beggars-five.vercel.app/overview/?s=2) |
| A/B 링크 클릭률 / 7일 재방문 | **+17% / +12%** | [메인 화면 A/B](docs/incidents/2026-10-17-home-ab.md) |
| API 응답 | **1.9초 → 8 ~ 16ms** | [ADR-011](api/docs/decisions/ADR-011-event-log-incremental-read.md) |
| 1인당 요청 | **90% 감소** | [CACHING-AND-ASSETS](docs/CACHING-AND-ASSETS.md) |
| LCP / TBT | **3.47s → 2.69s / 3.08s → 1.54s** | [SEO-ACTIONS](docs/SEO-ACTIONS.md) |
| 수집 누락 | **98 → 21건 장애 뒤 가드 9개** | [장애 회고](docs/incidents/2026-09-21-sweep-loss.md) |

- 기능 추가와 기술 도입 시 근거와 트레이드오프를 명확히 인지하고 개발
- 앱마다 다른 할인 형식을 **도메인 모델로 추상화**, 객체가 스스로 계산
- 할인 98 → 21건 누락 장애를 원인 4가지로 분해, 사고마다 그 자리를 막는 가드를 하나씩 더해 **가드 9개**로 재발 방지
- 필요성이 확인될 때마다 개선, 자동 롤백에서 **무중단 배포**까지 점진적 구현
- 화면 리뉴얼을 A/B 테스트, 링크 클릭률 **17%** / 재방문율 **12%** 향상
- 로그 누적으로 1.9초까지 느려진 API를 직접 측정, 증분 읽기로 **8~16ms**로 단축
- 스프린트마다 협업 규칙 점검 및 회고, 필요시 추가/수정/제거하며 **3차례 재정비**

네이버 카페 공유 직후(2026-09-11 18:42) 30분 동안 252명이 접속했습니다.

| 2026-09-11 카페 공유일 | 2026-10-03 토요일 오후 |
|:---:|:---:|
| <img src="web/public/overview/img/ga-realtime-2026-09-11.png" width="300" alt="30분 동안 252명"> | <img src="web/public/overview/img/ga-realtime-2026-10-03.png" width="300" alt="30분 동안 127명"> |

## 배경과 결정

### 배경

배달앱마다 할인 방식이 다르고 "최대 N원"이 실제 받는 금액과 달랐습니다. 할인 통계로 보면 같은 브랜드도 더 크게 보인 날이 앱마다 달라, 최근 한 달 쿠팡이츠 42%, 요기요 37%, 배민 33%, 땡겨요 19%였습니다(2026-12-06 기준). 사용자가 앱을 오가며 직접 비교해야 하는 불편을 문제로 정의했고, 웹을 먼저 내서 사용자 반응으로 수요를 확인한 뒤 구조를 키웠습니다.

### 목표

- 사용자의 실제 불편을 정의하고, 기획부터 운영까지 서비스 한 바퀴를 끝까지 경험하는 것.
- 반복은 AI 에이전트에 맡기고, 문제 정의와 검증에 집중하는 개발 방식을 만드는 것.

### 시도

- 직접 느낀 불편을 문제로 정의하고, 사용자 인터뷰와 프로토타입 실험으로 정의의 근거를 모았습니다.
- 할인 정보를 직접 수집해 만든 페이지를 [핫딜 커뮤니티에 공유](https://arca.live/b/hotdealhugi/178218753)하고 [사용자 반응](https://arca.live/b/hotdealhugi/178218753#comment)을 관측했습니다.
- 완벽한 설계보다 빠르게 만들고 부딪히고 개선하는 방식을 선택했습니다.
- 서비스에 대한 [실험](https://admitted-aardwolf-4a3.notion.site/bf002d73d52483a3a10f812bc4af81d6)과 사용자 반응을 [기록](https://admitted-aardwolf-4a3.notion.site/87802d73d5248367a59a81b56376f55f?v=3b602d73d524808084c3000cc08cfe4c)하고 다음 결정의 근거로 활용했습니다.
- 프로젝트를 진행하며 모은 데이터, 시행착오, 실패와 성공을 재료로 에이전틱 워크플로우를 도입했습니다.
- 개발자의 역할은 기능에 대한 이슈 생성, 설계 검토, 구현 평가, 종합 피드백.
- 에이전트의 역할은 설계, 구현, 피드백 반영, 시행착오 정리.
- 각각의 역할을 구분하되 누적된 수정사항을 개선/반영하는 라이프사이클을 설정했습니다.

### 결정

**할인 정책의 추상화.** 배달앱마다 할인 형식과 조건이 달랐습니다. 각 앱의 공통 조건을 계약으로 추상화하고 금액 계산은 [도메인 객체에 위임](api/docs/decisions/ADR-010-domain-judges-representative-amount.md)했습니다. 서버-클라이언트 데이터 동일성 보장을 위해 [공통 판정표](docs/incidents/2026-09-22-decision-table.md)를 정의했습니다.

**할인의 정합성.** 수집 실패가 “할인 없음”으로 보이지 않도록 `비식별`과 `할인 없음`을 별도 타입으로 나눴습니다. 비식별이 20% 이상이면 재수집과 개발자 확인을 요청하도록 테스트를 적용했습니다.

**할인의 개인성.** 사용자별 타겟 할인과 프로모션에 따라 할인 금액이 상이했습니다. 멤버십/비멤버십/비로그인 화면에서 동시에 정보를 수집하고 교차 검증해 공통된 금액만 사용자에게 제공했습니다.

**도입의 필요성.** “알고 있어서”보다 “우리 문제를 해결하기 위해”를 기술 도입의 근거로 삼았습니다. 커밋 충돌로 인한 개발 서버 데이터 유실이 발생한 뒤 **백업/롤백**을 구현하고, 배포 다운타임에서 500번대 요청이 발생했음을 모니터링하고 **무중단 배포**를 구현했습니다([배포 회고](docs/incidents/2026-09-03-deploy-rollback-to-zero-downtime.md)).

모든 결정은 버린 대안과 함께 [결정 기록(ADR)](api/docs/decisions/)으로 남겼습니다. 기술 선택 근거는 [TECH-CHOICES](docs/TECH-CHOICES.md)에 있습니다.

## 실험과 검증

**사용자 행동 관측과 실험.** 화면 리뉴얼을 A/B 테스트해 [링크 클릭률을 17%, 재방문율을 12% 높였습니다](docs/incidents/2026-10-17-home-ab.md). 사용자의 반응, 핵심 지표를 의사결정의 근거로 삼아 팀원들과 빠르게 협의하고 시도하고 피드백했습니다.

가설 13개를 세워 6개를 기각했습니다. 성공 기준을 먼저 적고, 기각된 기능은 지웠습니다.

| 실험 | 결과 | 기록 |
|---|---|---|
| 메인 화면 A/B (2026-10-05 ~ 17) | 쿠폰 카드 화면 채택, 링크 클릭률 +17%, 7일 재방문 +12%. 진 쪽 화면 코드 732줄 삭제 | [HOME-AB-LOG](docs/metrics/HOME-AB-LOG.md), [PR #97](https://github.com/woowacourse-teams/2026-to-discount/pull/97) |
| 상단 바 A/B | 검정력으로 "차이 없음" 판정 | [AB-TOPBAR](docs/metrics/AB-TOPBAR-20260915.md) |
| 첫 방문 안내 | 판정 기록 | [FIRST-GUIDE](docs/metrics/FIRST-GUIDE-20261016.md) |

### 개발자와 봇이 섞인 지표를 원장으로 재정의

- **제약** 트래픽이 작아 표본이 적고, 개발자와 봇 몇 명만 섞여도 실험 판정이 바뀝니다.
- **상황** 분석 도구 값에 개발자 접속과 여러 번 엿본 값이 섞여 실험 판정의 기준이 흔들렸습니다.
- **해결** 자체 원장으로 다시 세는 기준을 세워 개발자로 빠지던 실사용자 106명을 되찾았습니다. 메인 화면 A/B는 쿠폰 카드 화면을 채택했고, 상단 바 A/B는 검정력으로 "차이 없음"을 판정했습니다.
- **배운점** 숫자의 출처를 하나로 두고, 기대와 다른 결과도 그대로 기록해 다음 판단의 근거로 씁니다.

실험 판정 전체: [docs/metrics](docs/metrics/), [개요 페이지 실험과 검증](https://beggars-five.vercel.app/overview/?s=4)

## 트러블슈팅

**실패의 활용.** 배달앱 구조 변경으로 발생한 장애를 개선의 재료로 활용했습니다. 성공한 데이터 선반영, 접근성 트리/덤프 서버 도입, 파싱 방식 보완 등 장애 대응 과정에서 수집 로직을 개선했습니다. 근래 발생한 요기요 할인 페이지 변경에도 부분 실패가 노출되지 않았으며, 40줄 내외의 수정으로 대응했습니다.

**성능의 개선.** API 부하 테스트에서 특정 API 응답이 1.9s까지 느려진 것을 확인하고, 누적된 로그가 원인임을 파악해 증분 읽기 방식을 도입해 응답 시간을 8 ~ 16ms로 줄였습니다. Vercel 엣지 리퀘스트 한도가 임박해 CDN 캐시를 적용하고 1인당 요청을 90% 줄였습니다. SSR/지연 로딩/optional 글꼴 도입으로 LCP는 3.47s → 2.69s, TBT는 3.08s → 1.54s로 줄였습니다. 눈에 보이는/보이지 않는 수치를 지속적으로 추적하며 숨은 빈틈을 사전에 찾아 개선했습니다.

### 1. 할인 98건이 21건으로 노출 (2026-09-21)

- **제약** 할인 수집이 서비스의 핵심입니다. 끝난 할인이 남거나 살아 있는 할인이 사라지면 신뢰를 잃는데, 앱 화면을 읽는 수집은 늘 일부가 실패할 수 있습니다.
- **상황** 예약 수집에서 2건이 문구 길이 제한에 걸려 153건이 보류됐는데 "전수를 마쳤다"는 기록은 남았습니다. 내보내기가 그 기록을 믿고 배민 할인을 줄여 내보냈습니다.
- **해결** 원인을 4가지로 분해했습니다(전제가 문서에만 있음, 테스트 공백, 배포가 경고만 찍음, 기록의 진실성에 기댐). "모르면 내리지 않는다"는 기본값(08-16)은 이미 있었지만 거짓 기록에 뚫렸습니다. 그래서 반영이 보류되면 전수 기록을 남기지 않게 전제를 함수와 테스트로 옮겼습니다. 08-10부터 사고를 겪을 때마다 그 자리를 막는 가드를 하나씩 더했고, 10-23까지 9개가 됐습니다.
- **배운점** 헬스체크가 실패하면 이전 버전으로 되돌리는 배포는 이 장애보다 앞선 09-03에 넣었고, 09-14 첫 실제 롤백이 오탐이라 헬스체크를 30초 폴링으로 다듬었습니다. 문서의 전제는 코드로 옮기고, 검증 장치까지 검증하는 습관을 만들었습니다.
- **근거** [장애 회고](docs/incidents/2026-09-21-sweep-loss.md) · [배포 워크플로: 버전 파일, 링크 교체, 롤백](https://github.com/nn98/delivery-discount-api/blob/605b312614549a5edfa62653cde0e046eb474381/.github/workflows/deploy.yml#L11-L46) · [커밋 36640ab: 링크 교체 배포](https://github.com/nn98/delivery-discount-api/commit/36640ab6f482da98ba0e869f8e66ea63e9de878b) · [커밋 1e512f9: 헬스체크 30초 폴링](https://github.com/nn98/delivery-discount-api/commit/1e512f9dfd66a6853e4b3e0d02a83ee178b872d3) · [stage_deploy.py: 원자적 교체와 롤백](https://github.com/woowacourse-teams/2026-to-discount/blob/3936a03b292e9c1ea3a5dec255be2e2d54aca251/api/deploy/prod/stage_deploy.py#L40-L225) · [PR #188 무중단 교대](https://github.com/woowacourse-teams/2026-to-discount/pull/188)

### 2. 서버와 프론트에 중복된 할인 판정

- **제약** 서버가 판정해 내려준 순서를 프론트가 필터와 정렬에서 자기 판정 코드로 다시 세웠습니다. 한쪽만 고치면 두 순서가 어긋납니다.
- **상황** "최고 할인 후보인가, 정렬에 얼마로 기여하나"가 서버(Java)와 프론트(JavaScript)에 따로 있었고, 특정 메뉴 쿠폰에서 판정이 달랐습니다. 요기요는 메뉴 할인과 정률 쿠폰을 겹쳐 쓰는데 모델은 하나만 골랐습니다.
- **해결** 입력 조건 조합(확실도, 할인 종류, 품절)마다 기대 결과를 적은 판정표(JSON 한 파일)를 두 언어의 테스트가 같이 읽게 했습니다. 겹쳐 쓰는 쿠폰은 쿠폰 배열 전면 재설계(원장 363줄) 대신 오퍼 계약에 칸 둘(`tierMode`, `cap`)을 더하는 최소 변경으로 받았고, 대표 금액은 도메인 객체(`amountAsOf`)가 계산합니다.
- **배운점** 판정표는 8행에서 검토를 거쳐 조합 30가지를 빠짐없이 채웠고, 1+1 행사가 들어올 때 구조 변경 없이 10행만 더해 40행으로 받았습니다. 추상화는 확장 방향이 보일 때 둡니다.
- **근거** [판정표 certainty-cases.json](api/src/test/resources/contracts/certainty-cases.json) · [Java 테스트가 판정표를 읽는 자리](https://github.com/woowacourse-teams/2026-to-discount/blob/3936a03b292e9c1ea3a5dec255be2e2d54aca251/api/src/test/java/com/discounttracker/offer/OfferComparisonTest.java#L14-L35) · [JS 테스트가 같은 표를 읽는 자리](https://github.com/woowacourse-teams/2026-to-discount/blob/3936a03b292e9c1ea3a5dec255be2e2d54aca251/web/src/filters.test.js#L111-L125) · [오퍼 계약의 tierMode, cap](https://github.com/woowacourse-teams/2026-to-discount/blob/3936a03b292e9c1ea3a5dec255be2e2d54aca251/api/src/test/resources/contracts/offer-cases.json#L15-L35) · [OfferRecord.amountAsOf](https://github.com/woowacourse-teams/2026-to-discount/blob/3936a03b292e9c1ea3a5dec255be2e2d54aca251/api/src/main/java/com/discounttracker/offer/OfferRecord.java#L210-L247) · [ADR-010 도메인이 대표 금액을 판정](api/docs/decisions/ADR-010-domain-judges-representative-amount.md)

### 3. 1.9초까지 느려진 API를 직접 측정해 발견

- **제약** 서버 1대에서 첫 화면마다 불리는 API라, 느려지면 모든 방문자가 기다립니다. 이벤트 원장은 다른 분석 도구도 읽어 형식을 바꾸기 어려웠습니다.
- **상황** 요청마다 이벤트 로그 34만 줄(177MB)을 처음부터 읽고 있었습니다. 로그는 하루 약 5천 줄씩 늘었습니다.
- **해결** 대안 5개(쓸 때 집계, 파일 분할, SQLite, 기능 끄기, 증분 읽기)를 기준을 세워 비교하고, 읽은 바이트 위치를 기억해 새 줄만 더하는 증분 읽기를 골랐습니다. 배포 전후 같은 방법으로 재어 8 ~ 16ms를 확인했고, 기동 때 전체 읽기는 스냅샷으로 줄였습니다.
- **배운점** "자라는 파일을 요청 경로에서 통째로 읽지 않는다"를 팀 규칙으로 남겼습니다. 다음 단계로 응답 시간 경보를 준비하고 있습니다.
- **근거** [장애 회고](docs/incidents/2026-10-14-event-log-full-read.md) · [EventLog.readFrom(offset)](https://github.com/woowacourse-teams/2026-to-discount/blob/3936a03b292e9c1ea3a5dec255be2e2d54aca251/api/src/main/java/com/discounttracker/analytics/EventLog.java#L55-L90) · [ADR-011 증분 읽기와 스냅샷](api/docs/decisions/ADR-011-event-log-incremental-read.md) · [커밋 a6629aa: 새 줄만 읽는다](https://github.com/woowacourse-teams/2026-to-discount/commit/a6629aab04f2f701fdb18a18cb1c4fa80cf69767) · [PR #89 스냅샷](https://github.com/woowacourse-teams/2026-to-discount/pull/89)

### 4. AI 에이전트의 반복 실수를 구조로 차단

- **제약** 3인 팀이 속도를 내려면 구현을 에이전트에 맡겨야 했고, 결과를 사람이 매번 다 볼 수는 없었습니다.
- **상황** 정한 것을 다시 묻거나, 고쳤다고 하고 반영하지 않는 일이 반복됐습니다.
- **해결** 정정과 자기 점검 127건을 분류해 반복 실수 30가지 중 14가지를 명령 차단 훅, 커밋 전 비밀값 검사, 테스트로 옮겼습니다.
- **배운점** 반복되는 실수는 주의가 아니라 구조로 막습니다. 에이전트의 결과는 확인한 자리(커밋, 로그, 출력)로 검증합니다.
- **근거** [개발 워크플로 설계](docs/design/119-dev-workflow-asbuilt.md) · [워크플로 구축 회고](docs/incidents/2026-10-21-dev-workflow-build.md)

장애 회고 전체: [docs/incidents](docs/incidents/)

## 기타 상세

### 아키텍처

```mermaid
flowchart LR
  P["실제 폰 7대"] -- 화면 덤프 --> C["수집 PC<br/>하루 3회"]
  C -- 검증 통과분 --> L[("원장<br/>덧붙이기만 함")]
  L -- export.json --> S["api<br/>Spring Boot · 서버 1대"]
  S -- 할인 JSON --> W["web<br/>React · Vercel"]
  W -- 클릭 이벤트 --> E[("JSONL 이벤트 원장<br/>증분 읽기")]
```

- 서버에 있던 할인 상세가 빠지는 반영은 배포 전 검사가 막습니다. 사람이 승인해야 통과합니다.
- 배포 중 30초 동안 응답이 없으면 이전 버전으로 자동 복구합니다.
- 판정표 한 파일을 서버(Java)와 프론트(JS) 테스트가 함께 읽어, 두 언어의 판정이 어긋나지 않게 합니다.

```mermaid
flowchart LR
  O["OfferRecord<br/>amountAsOf(시각) → 대표 금액"] -- "1 : N" --> T["DiscountTier<br/>할인 구간, cap"]
  J["판정표 JSON<br/>확실도 × 종류 × 품절 = 40행"] -- 읽음 --> JT["Java 테스트<br/>OfferComparisonTest"]
  J -- 같은 표 --> JS["JS 테스트<br/>filters.test.js"]
```

자세히 보기: [ARCHITECTURE](docs/ARCHITECTURE.md), [개요 페이지 기술 구조](https://beggars-five.vercel.app/overview/?s=5)

### 기술 스택

| 영역 | 기술 |
|---|---|
| Backend | Java 17, Spring Boot 4.1, JSONL 이벤트 원장 |
| 수집 | Python, ADB, uiautomator |
| Web | React 18, Vite |
| Infra | GitHub Actions, Linux (systemd, nginx), Vercel |
| 데이터와 실험 | PostHog, GA4, 자체 원장 재집계 |

선택 근거: [TECH-CHOICES](docs/TECH-CHOICES.md)

### 개발 방식

| 커밋 | 병합한 PR | 결정 기록(ADR) | 공개 장애 회고 |
|:---:|:---:|:---:|:---:|
| 4,151 | 749 | 60 | 7 |

2026-12-06 기준, 서비스 저장소(이 저장소, 커밋 2,061, PR 306, ADR 19)와 비공개 수집기 저장소(커밋 2,090, PR 443, ADR 41) 합계.

**워크플로우 자동화.** 반복 작업과 시행착오, 의사결정과 트러블슈팅 기록을 명세하고, 명세 기반으로 자동화된 GitHub Actions 파이프라인을 적용했습니다. 에이전트를 지적하고 정정한 기록은 규칙, 스킬, 하네스로 정제했습니다.

- 이슈에 `ready` 라벨을 달면 AI 세션이 설계, 구현, 리뷰, 병합 뒤 요약까지 이어 갑니다. 사람은 설계와 병합 두 곳에서 승인합니다.
- 웹 화면은 `preview/<이름>` 브랜치의 미리보기로 확인한 뒤 병합합니다.

자세히 보기: [작업 가이드](docs/WORKFLOW.md), [개요 페이지 과정](https://beggars-five.vercel.app/overview/?s=7)

### 협업

**공유하는 목표.** 명확한 공통의 목표가 견고한 협업의 기반이라 생각했습니다. “사용자가 있는 서비스를 운영”, “같이 일하고 싶은 사람이 되기”라는 개발적/개발외적 목표를 설정하고 각자의 목표를 다잡고 상기하며 방향성 상실 없이 프로젝트를 이어갈 수 있었습니다([COLLABORATION](docs/team/COLLABORATION.md)).

**감사와 회복탄력성.** 우테코 소프트 스킬 강의를 참고해 의견 교류와 피드백에서 의식적으로 서로 감사하고, 고난이 찾아올 때도 혼자서 고민하기보단 팀원들과 소통하며 감정을 표현했습니다. 의식적으로 긍정과 교류를 반복하는 것이 결과적으로 자연스러운 긍정을 창출함을 확인했습니다.

### 릴리즈 노트

| 시기 | 내용 |
|---|---|
| 2026. 07 | 서비스 시작(07-29). 08-03 팀 활동 시작, 웹 먼저 출시. 08-29 네 앱 무인 수집 전환 |
| 2026. 09 | 3일 자동 롤백 배포 도입, 17일 배민 값을 되찾자 수집 단계가 92분으로 늘었고 20일 2분으로 줄임, 21일 수집 누락 장애 대응 |
| 2026. 10 | 메인 화면 A/B(5 ~ 17일) 링크 클릭률 +17%, 17일 실시간 인기 순위 추가, 28일 무중단 배포 |
| 2026. 11 | 재방문 사용자 PMF 설문, 서비스 이름 SaveEats로 통일, 18일 할인 통계 페이지(/insight) 공개, 26일 네이버페이 현장결제 표시, 29일 제보에 운영자 답변 |
| 2026. 12 | 3일 할인 기록 그래프를 앱별 곡선으로 교체, 4일 배민 사전예약(특정 메뉴 선착순) 할인 분리 |

### 저장소 구조

| 경로 | 역할 |
|---|---|
| [`api/`](api/) | 할인 판정과 정렬 |
| [`web/`](web/) | 화면 |
| [`docs/`](docs/) | 설계, 결정 기록, 회고, 실험 판정 |

수집기는 비공개 저장소에 있습니다([ADR-002](docs/decisions/ADR-002-mono-is-the-public-source.md)). 처음이면 [온보딩](ONBOARDING.md)부터 읽습니다.

### 실행 방법

```bash
cd api && ./gradlew bootRun            # http://localhost:8080/api/brands
cd web && npm install && npm run dev   # http://localhost:5173
```

- 요구 사항: Java 17, Node.js
- 할인 데이터 경로(`DISCOUNT_EXPORT_PATH`)를 주지 않으면 스키마 예시 데이터만 뜹니다. 데이터 경로, 로컬 api 연결, 테스트 명령은 [온보딩](ONBOARDING.md#실행)에 있습니다.
- 수집기(폰 판독)는 비공개 저장소라 이 저장소에서는 돌리지 않습니다.

### 팀

| <img src="https://github.com/nn98.png" width="96"> | <img src="https://github.com/everypine.png" width="96"> | <img src="https://github.com/miniminjae92.png" width="96"> |
|:---:|:---:|:---:|
| [nn98](https://github.com/nn98) | [everypine](https://github.com/everypine) | [miniminjae92](https://github.com/miniminjae92) |

우아한테크코스 8기 팀 오늘의 할인.
