# 저사양 기기 체감 성능 측정 (2026-10-16)

코드는 고치지 않았다. 측정과 보고만 한다. 관측과 추정을 구분해 적는다.

## 0. 먼저 볼 것: 운영 웹이 내려가 있다

- 관측: `https://beggars.vercel.app/` 이 2026-10-16 00:3x(KST)에 HTTP 402, 헤더 `X-Vercel-Error: DEPLOYMENT_DISABLED`, 본문 `Payment required`를 돌려준다. `/?home=a`도 같다.
- 관측: API `https://bebeggars.duckdns.org/api/brands`는 200, 158,426B(gzip 응답 확인).
- 그래서 실험실 측정은 운영 대신 **현재 소스를 빌드해 로컬 서버(localhost:5173)에서** 했다(실제 API 사용). 원인(결제 한도/수동 중지)은 확인 못 했다. Vercel 대시보드 확인이 필요하다.

## 1. PostHog 실사용 ($web_vitals, ms, CLS 단위 없음)

p50 / p75 / p90 / p95, n = 표본 수.

### 7일
| 기기 | 지표 | n | p50 | p75 | p90 | p95 |
|---|---|---|---|---|---|---|
| Mobile Android | LCP | 590 | 812 | 1492 | 2610 | 3532 |
| Mobile Android | INP | 334 | 104 | 136 | 184 | 243 |
| Mobile Android | FCP | 717 | 700 | 1436 | 2544 | 3581 |
| Mobile Android | CLS | 422 | 0 | 0 | 0.009 | 0.018 |
| Mobile iOS | LCP | 187 | 782 | 1422 | 3288 | 3918 |
| Mobile iOS | INP | 133 | 48 | 56 | 86 | 112 |
| Desktop Windows | LCP | 96 | 736 | 1237 | 2200 | 2807 |
| Desktop Windows | INP | 64 | 56 | 64 | 88 | 111 |

### 14일
| 기기 | 지표 | n | p50 | p75 | p90 | p95 |
|---|---|---|---|---|---|---|
| Mobile Android | LCP | 1764 | 692 | 1104 | 2294 | 3246 |
| Mobile Android | INP | 911 | 104 | 136 | 192 | 244 |
| Mobile Android | FCP | 2227 | 616 | 1012 | 2170 | 3156 |
| Mobile Android | CLS | 1185 | 0 | 0 | 0.004 | 0.036 |
| Mobile iOS | LCP | 606 | 596 | 1044 | 2045 | 3249 |
| Mobile iOS | INP | 360 | 48 | 56 | 72 | 104 |
| Desktop Windows | LCP | 313 | 732 | 1300 | 2362 | 3102 |
| Desktop Windows | INP | 185 | 56 | 80 | 117 | 152 |

### 안드로이드 구분 (14일)
- 브라우저 LCP p75/p95: Samsung Internet n=1036 1125/3199, Chrome n=640 1069/3259, Whale n=103 980/2509.
- 브라우저 INP p75/p95: Samsung 136/230, Chrome 136/256, Whale 156/262.
- 뷰포트 폭 LCP p75/p95: 384(n=622) 1047/3271, 411(n=590) 1113/2861, 360(n=357) 1040/2936. 표본 20 미만 폭(406, 374, 749 등)은 p75가 1.8~2.4s로 높으나 표본이 적어 참고만.
- 해석(추정): 뷰포트·브라우저로는 저사양을 가르지 못한다. 기기 메모리/코어 속성이 없다. p90~p95 꼬리(LCP 2.3~3.5s)가 저사양+느린 망 사용자일 가능성이 높지만 근거는 없다.
- 관측: 안드로이드 INP p75 136ms는 iOS(56)와 Windows(64~80)의 약 2배. Core Web Vitals 기준(200ms)은 p95까지 넘지 않는다(p95 244는 살짝 넘음).

## 2. 실험실 측정

조건: Edge 헤드리스, Lighthouse(devtools 스로틀), 모바일 에뮬레이션 360x780 dpr 2.625, 네트워크 RTT 150ms/1.6Mbps(Slow 4G), CPU 4배·6배. 각 3회. 로컬 서버는 brotli로 서빙하고 API는 운영 실서버. 운영 CDN이 아니라 정적 서버라 TTFB 차이가 있다. Lighthouse UA는 앱이 분석을 끈다(`Chrome-Lighthouse` 감지)라 PostHog 로딩은 이 측정에 안 들어갔을 수 있다(미확인).

중앙값(ms). brands 시작·끝은 내비게이션 기준.

| 페이지 | CPU | FCP | LCP | TBT | TTI | /api/brands 시작 | 끝 | 전송 |
|---|---|---|---|---|---|---|---|---|
| 기본 | 4x | 3779 | 6288 | 310 | 6300 | 3558 | 5559 | 20.4KB(원본 158KB) |
| 기본 | 6x | 4148 | 6751 | 370 | 9043 | 3946 | 5968 | 같음 |
| ?home=a | 4x | 3932 | 6578 | 500 | 8812 | 3724 | 5758 | 같음 |
| ?home=a | 6x | 4192 | 6812 | 505 | 9120 | 3983 | 6013 | 같음 |

범위(3회): 기본4x LCP 6078~6623, 기본6x 6500~7329, a안 4x 6421~6585, a안 6x 6617~6911. CLS 0.002~0.017.

긴 작업(50ms 초과, 대표 1회): `index-*.js` 약 500~810ms 1건(시작 약 2.9~3.3s, 메인 번들 평가/첫 렌더), 그 뒤 약 5.5~6.1s에 150~170ms, 출처 미표기 작업 150~320ms가 5.7~6.1s와 8.5~9.5s에 각 1건. ?home=a는 `?home=a` 문서 출처의 200~320ms 작업 2건이 더 있어 TBT가 +150~200ms(관측; 원인은 홈 a안 렌더로 추정).
JS 실행 시간: index 번들 스크립트 350~520ms(총 1.0~1.4s, 평가 구간 포함), 문서/미표기 1.2~2.4s, Unattributable 0.3~0.5s.

### 시간 흐름 (기본 4x, 관측)
- 약 2.9s 메인 번들 실행 시작(650ms 긴 작업) -> FCP 3.8s -> **3.6s에야 /api/brands 요청 시작** -> 끝 5.6s(응답 2.0s) -> LCP 6.3s(응답 끝에서 약 0.7s 뒤).
- 해석: LCP가 브랜드 응답에 직접 매달려 있다(응답 끝+약 0.7s = LCP). 파싱·첫 카드 그리기 구간은 약 0.7s(파싱과 렌더가 섞여 분리 못 함).
- 참고: 배너는 index.html 인라인 스크립트로 일찍 요청하는데, brands는 번들 실행 뒤에 시작한다.

## 3. 번들 (npm run build, dist/assets)

| 파일 | 원본 | gzip |
|---|---|---|
| index-*.js | 283.18KB | 103.55KB |
| posthog-*.js | 257.83KB | 85.49KB |
| index-*.css | 93.21KB | 25.92KB |
| coupon-card-*.css | 25.13KB | 5.85KB |
| FilterSheet | 6.93KB | 2.65KB |
| SurveyCard | 6.28KB | 2.94KB |
| FirstVisitGuide | 3.51KB | 1.63KB |
| HiddenBrandsSheet / HideBrandAsk / SurveyDock | 1.63 / 1.11 / 0.90KB | 0.79 / 0.64 / 0.52KB |

- 초기 경로(index js+css+coupon css) gzip 약 136KB. 코드로 확인: posthog는 `main.jsx`에서 load 이벤트 뒤 `requestIdleCallback`(최대 4초)으로 동적 import. **초기 경로에 안 끼지만**, 느린 기기에서 load 직후 85KB 내려받고 실행해 긴 작업이 된다(위 5.5~6s 작업 후보, 미확인).
- 폰트: Pretendard 쪼갠 조각 optional 로딩(index.html).

## 4. 병목 상위 3개

1. **/api/brands 요청이 늦게 시작하고 LCP를 막는다(관측).** 번들 실행 후 3.4~4.4s에 시작, 응답에 2.0s(Slow 4G 지연이 대부분, 20KB), LCP = 응답 끝 + 0.7s. 배너처럼 index.html에서 일찍 쏘면 요청이 약 2.9s~3.5s 앞당겨질 가능성(추정).
2. **메인 번들 평가 긴 작업 500~810ms(관측).** 4x->6x에서 길어짐. FCP도 이 뒤에 온다. 기본 코드 분할(수치상 index 103KB gzip) 여지 있음.
3. **첫 화면 이후 연쇄 긴 작업(관측), 원인은 추정.** 5.5~6.1s 150~170ms, 150~320ms 작업과 8.5~9.5s 작업 -> TTI 6.3~9.2s, TBT 310~570ms. 브랜드 응답 파싱과 카드 렌더, 그리고 posthog/GA 지연 로딩이 후보. 실사용 안드로이드 INP p75 136ms와 방향이 맞는다. ?home=a는 TBT +150~200ms.

## 5. 개선 후보 (효과는 추정)

| 후보 | 효과 추정 | 비용 |
|---|---|---|
| brands도 index.html 인라인 early fetch(배너와 동일 패턴), `api.js` fetchBrands가 소비 | 저사양 LCP -2~3s(실험실 기준, 실사용은 훨씬 작을 것) | 낮음. 배너 코드 재사용 |
| 번들 평가 분할: 첫 화면 밖 컴포넌트 lazy, 큰 모듈 지연 | 긴 작업 -100~300ms, FCP 소폭 | 중. 번들 분석 필요 |
| brands 응답 카드 점진 렌더(첫 N개 먼저) 또는 `startTransition` | 파싱 후 0.7s 구간 단축, TBT 감소 | 중 |
| posthog/GA 로딩을 더 늦추거나 `visibilitychange`/첫 입력 뒤로 | 로드 직후 긴 작업 제거, INP 영향 감소 | 낮음. 이벤트 유실 위험 검토 |
| ?home=a의 추가 긴 작업 점검 | TBT -150~200ms | 낮음~중 |

## 6. 측정 못 한 것

- 운영 도메인(402 중단). CDN/엣지 TTFB, 실제 Vercel 압축 반영 못 함.
- 실제 저사양 기기(안드로이드 실기). CPU 스로틀은 에뮬레이션이라 메모리·스토리지 차이를 모른다.
- 첫 카드가 그려진 정확한 시각(별도 마크 없음). "응답 끝 -> LCP" 약 0.7s로 대체.
- PostHog 로딩 비용: Lighthouse UA에서 분석이 꺼져 있어 PostHog 번들이 실제로 로드됐는지 확인 못 함.
- 실사용 저사양 구분 속성(기기 메모리, 코어 수)이 PostHog에 없어 저사양 사용자만 따로 못 뽑음.
- 긴 작업 중 출처 미표기 건의 정체(posthog인지 렌더인지).
