# 이 프로젝트에 적용된 것들: 한 장 요약

무엇이 실제로 돌고 있는지를 한자리에 모은다. **이 문서는 목록이고, 왜
그렇게 골랐는지는 각 문서에 있다.**

| 알고 싶은 것 | 볼 문서 |
|---|---|
| 스택을 왜 골랐나 | [TECH-CHOICES.md](TECH-CHOICES.md) |
| 어떻게 빌드, 배포, 운영하나 | [DEV-ENVIRONMENT.md](DEV-ENVIRONMENT.md) |
| 이벤트 분석에 무슨 공학을 넣었나 | [ANALYTICS-CAPABILITY.md](ANALYTICS-CAPABILITY.md) |
| 지표가 어떻게 움직였나 | [metrics/SERVICE-METRICS.md](metrics/SERVICE-METRICS.md) |
| 검색 노출에서 무엇을 고쳐야 하나 | [SEO-ACTIONS.md](SEO-ACTIONS.md) |

---

## 한 줄 정의

배달의민족, 쿠팡이츠, 요기요, 땡겨요 네 앱의 **브랜드 할인을 한 화면에서
견주는** 페이지다. 로그인이 없고, 사용자는 카드를 보고 앱 딥링크로 나간다.
**전환 = 앱으로 나감**이고 그 뒤는 우리가 못 본다.

---

## 1. 제품 기능

| 기능 | 상태 | 비고 |
|---|---|---|
| 브랜드별 4개 앱 할인 비교 카드 | 운영중 | 브랜드 110여 개 |
| 최고 할인 강조(hero) | 운영중 | 같은 브랜드 안에서 가장 큰 할인 |
| 앱 딥링크 이동 | 운영중 | `brands.yml`의 앱별 링크. 배너 오퍼는 배너 자기 링크가 이긴다 |
| 분류 필터 | 운영중 | |
| 브랜드 검색 | 운영중 | 검색 확정 시 분류를 비운다(분류에 막혀 0건 나오던 버그 수정) |
| 정렬 | 운영중 | 확정 금액 기준(ADR-016) |
| 당일 행사 배너 | 운영중 | 진행 막대(4.3초), hover 정지, 매진 표시 |
| 누적 쿠폰(복합) 표기 | 운영중 | ADR-019, 대표금액은 사다리 꼭대기 |
| 미확인 값 표기 | 운영중 | 모르는 값을 지어내지 않는다 |
| 담아보기(장바구니) | **꺼둠** | `CART_ENABLED = false`. 침투율 3.0%로 껐다 |
| 멤버십 비교 | **제거됨** | 최근 7일 사용 0% |

## 2. 데이터 수집 (tracker)

| 무엇 | 어떻게 |
|---|---|
| 수집 방식 | Python + ADB CLI, **USB 실기**(에뮬레이터 탐지 회피) |
| 수집 주기 | 하루 3회 배치(시각은 tracker `docs/setup/ROUTINE-SPEC.md`). 실시간 아님 |
| 판독 | 화면을 매번 다시 읽는다. 앱 내부 API 안 씀(비공개 API, 약관) |
| 실패 안전장치 | **못 읽으면 아무것도 안 한다**(no-op) + 재시도 3회 |
| 최신성 가드 | 커밋된 `export.json`이 서버 실물보다 오래됐거나 상세 필드만 빈 경우 배포 중단 |

**네 앱 모두 자동 경로가 있다**(2026-08-29 기준). 처음에는 배민만 자동이고
나머지 셋은 사람이 스크린샷을 찍어 넘기기로 했다(tracker ADR-013). 그 뒤 앱들이
화면을 고치면서 목록에 텍스트가 생겨 그 전제가 깨졌다.

| 앱 | 읽는 화면 | 걸리는 점 |
|---|---|---|
| 배달의민족 | 브랜드관 딥링크, `배짱할인 > 오늘의 핫딜` | 없음 |
| 쿠팡이츠 | `위클리 슈퍼딜` 허브 | 허브 주소가 날마다 바뀌어 앱 홈에서 키를 줍는다 |
| 땡겨요 | `혜택 > 브랜드쿠폰` | 콜드 스타트마다 온보딩 모달을 꺼야 한다 |
| 요기요 | 브랜드관 목록 + 별도 행사 페이지 | 행사 페이지는 주소가 난수라 사람이 링크를 넣어 준다 |

**남은 수동 경로는 화면에 텍스트가 없는 곳뿐이다.** 땡겨요 `오늘 땡길만한
브랜드`, 요기요 행사 페이지의 이미지 항목이 여기에 해당한다. `scripts/full_audit.py`가 네 앱을
한 번에 훑는다.

### 배너 루틴: 새벽에 올리고 발급 전에 확인만

핫딜은 하루 안에도 바뀐다(실측: 전날 8,000원이던 처갓집이 다음 날 7,000원).
그래서 둘로 나눴다. 로컬 기기의 Windows 작업 스케줄러가 돌린다.

| 시각 | 하는 일 |
|---|---|
| **02:00** `banner-routine` | 그날 핫딜을 읽어 배너를 맞춘다(배민 + 쿠팡이츠) |
| **10:00** `banner-verify` | `--verify`. 어긋났는지만 본다. **고치지 않는다** |

검증이 안 고치는 이유는 선착순 발급이 11시이기 때문이다. 그 직전에 기계가 배너를
갈아치우면 그 순간 화면을 보던 사람이 다른 금액을 본다. 어긋났다는 사실만
남기고(종료코드 0 같음 / 1 다름 / 2 못 읽음) 사람이 판단한다.

**조건 승계.** 최소주문금액은 핫딜 카드에 없고 상세를 열어야 나온다. 같은
브랜드의 지난 배너가 이번 문구를 통째로 품고 있으면(사람이 `16,000↑, `를
앞에 붙여 둔 경우) 지난 배너가 이긴다. `minOrder`도 물려받는다. 쿠팡이츠
배너는 상한을 못 읽으면 오늘 배너 → 지난 배너 순으로 물려받는다. 뽑고
나면 화면에서 상한이 사라지는데, 그때마다 배너가 퇴화하면 안 되기 때문이다.

## 3. 백엔드 (api)

Java 17 + Spring Boot 4.1, **DB 없음**(할인 234건 규모, 2026-12-26. 파일로 충분).

| 무엇 | 어디 |
|---|---|
| 엔드포인트 | `/api/brands`, `/api/banners`, `/api/reload`(서버 안 직접 호출만), `/api/events`, `/api/survey`, `/api/share-links`, `/api/reports`, `/api/push/**`. 목록은 [api/README.md](../api/README.md) |
| 도메인이 규칙을 든다 | `OfferRecord.status()/isExpired()/liveTiers()`, `Offer.preferredOver()`, `Banner.resolvedFor()` |
| 브랜드 지식 단일 출처 | `brands.yml`. 고치고 `/api/reload`만 부르면 반영 |
| 예외 처리 | `GlobalExceptionHandler`. 내부 경로 은닉(`{"error":"internal_error"}`), 정상 404는 500으로 안 바꾼다 |
| 이벤트 수집 | 공개 쓰기 엔드포인트 + **이름 화이트리스트**(`EventController.ALLOWED_EVENTS`, 55종) |
| 공개 쓰기 제한 | IP 해시별 분당 제한: 이벤트 120건, 푸시 구독 10건(구독 총 20,000건 상한), 공유 링크 만들기 30건. IP는 `X-Real-IP` 기반(`hashForLimit`) |
| 개인정보 경계 | 검색어 원문은 안 남긴다(props 화이트리스트, 테스트로 고정). `ipHash`는 날짜별 솔트 |

## 4. 프론트 (web)

React 18 + Vite 5, 정적 `dist/`. 라우터는 안 쓴다. **홈(`/`)만 Vercel 함수가 요청 시점 데이터로 SSR한다**(2026-10-01, [web/ADR-003](../web/docs/decisions/ADR-003-home-ssr.md)). 브랜드 페이지는 정적 HTML이다.

| 무엇 | 어떻게 |
|---|---|
| API 호출 | 동일 출처. vite proxy(개발) + vercel rewrites(배포) 같은 규칙, CORS 프리플라이트 자체가 안 생김 |
| A/B 배정 | `visitorId` FNV-1a 해시로 **즉시** 결정(깜빡임이 실험을 오염시키므로) |
| 계측 | 이벤트 하나를 만들어 서버 큐와 PostHog로 동시에 부친다 |
| SEO 프리렌더 | 빌드 후 `prerender.mjs`가 크롤러용 본문 주입 + `robots.txt` + `sitemap.xml`(111 URL) + `/brand/*.html` 110장 |
| 소유 확인 | 구글, 네이버 verification 메타 태그 배포됨 |
| 보안 헤더 | `vercel.json`: `X-Content-Type-Options: nosniff`, `Referrer-Policy: strict-origin-when-cross-origin`, `Permissions-Policy`, `X-Frame-Options: SAMEORIGIN`(`/about`, `/overview`는 임베드를 위해 제외) |
| 하이드레이션 시각 고정 | `web/src/pageNow.js`. 서버가 `renderedAt`을 `window.__SSR__`에 싣고, 하이드레이션이 끝날 때까지 '오픈 전' 판정 시각을 그 시각에 고정한다(CDN이 든 HTML과 어긋나는 오류 방지) |
| 지연 로딩 재시도 | `web/src/lazyRetry.js`의 `importRetry`가 `React.lazy` import를 한 번 더 시도한다 |
| 소개 페이지 | `/about`(`web/public/about/index.html`, 6장). `?s=1..6`은 한 장만 보이는 임베드 모드(Google Sites 등) |
| 링크 미리보기 | `og:image`는 `/og-image.png`(1200x630) |

## 5. 관측과 분석

**원장(`events.jsonl`)이 제품 이벤트의 권위 있는 기록이고, PostHog은 탐색용이다.**
겹치는 범위에서 숫자가 갈리면 원장이 이긴다. 원본이 변형 없이 남아
재계산이 되기 때문이다.

```
탐색은 PostHog에서, 판정은 원장에서.
```

| 무엇 | 어떻게 |
|---|---|
| 이중 기록 | 서버 원장 + PostHog. PostHog 전달은 파일 outbox(재시도, dead-letter, 격리) |
| 중복 제거 | 클라이언트 `eventId` → PostHog `$insert_id` |
| 유실 방지 | `page_exit`은 `sendBeacon`(`text/plain`으로 받아 프리플라이트 회피) |
| 계약 검사 | 프론트 `track()` 호출을 정적 추출해 서버 화이트리스트와 대조. **잊으면 CI가 실패** |
| 개발 트래픽 판정 | `experiments.py`의 `looks_developer()` **한 곳**. `?dev=1` 또는 세션 내 폭 2개+ & 최대 800px 이상 |
| 분석 도구 | `scripts/experiments.py`. `audit/daily/segments/compare/features/funnel/paths/top/power` |
| 통계 | 두 비율 z검정, Wilson 신뢰구간, 검정력 기반 표본 크기. 직접 구현, `--selftest`로 고정 |
| 편향 방지 | 집계 단위가 **사람**. 한 명이 43번 눌러도 1. 중앙값과 최다 1명을 같은 표에 찍어 왜곡을 눈치챌 수 있게 |

## 6. CI/CD와 운영

| 무엇 | 어떻게 |
|---|---|
| 저장소 구조 | 사람은 모노레포에만 커밋 → `mirror-deploy-repos.yml`이 `rsync -a --delete`로 개별 배포 저장소에 미러 |
| web 배포 | Vercel 자동 |
| api 배포 | 미러 저장소 `nn98/delivery-discount-api`의 self-hosted 러너가 `main` push마다 빌드, 재시작, 헬스체크. 배포 워크플로 정본은 mono `api/.github/workflows/deploy.yml`이고 미러가 복사한다. mono에서는 돌지 않는다(ADR-002) |
| 무중단 배포 | 임시 인스턴스를 먼저 띄우고 본 인스턴스를 교체한다. 실패하면 이전 jar로 되돌린다. [api/deploy/prod/README.md](../api/deploy/prod/README.md) |
| 부하 시험 | 개발 조회 API에 k6로 단계별 부하를 걸고 서버 자원을 감시한다. 운영 URL은 막는다. [api/load-tests/README.md](../api/load-tests/README.md) |
| 검증 | `check-web.yml`, `check-project-structure.yml`. GitHub 호스팅 러너에서만(배포 권한 있는 러너엔 PR 트리거 안 붙임) |
| 주간 모니터링 | tracker 저장소 `weekly.yml` 월요일 09:00 KST. 어느 플랫폼을 다시 훑어야 하는지 |
| 백업 | 코드와 수집 원장은 **git 커밋 자체가 백업**(DB가 없다). 비공개 운영 저장소가 정한 파일은 하루 한 번 따로 백업하고, 대상의 정본은 그 저장소 문서다 |
| 로그 | Logback → systemd journal |

## 7. 결정 기록 (ADR)

| ADR | 무엇 |
|---|---|
| ADR-005 | 자체 수집(first-party analytics)을 둔 배경 |
| ADR-013 | 전자동 캡처를 포기하고 실기로 전환 |
| ADR-016 | dedup 시 확정(confirmed)이 최신성보다 우선 |
| ADR-019 | 누적 쿠폰 tier, 대표금액은 사다리 꼭대기 |

### 리워드 설문

접속일 7일 이상, 전환 5회 이상인 사람에게만 브랜드 그리드 첫 줄에 한 문항
설문 카드를 띄운다. 답하면 기프티콘 번호를 화면에 바로 준다.

- 판정과 발급은 전부 서버가 한다. 리워드가 걸린 판정을 브라우저에 두면
  `localStorage`를 고쳐 누구나 받아간다.
- `GET /api/survey?visitorId=` 로 띄울지 묻고, `POST /api/survey` 로 답한다.
- 값은 `gifticons.yml`(jar 밖, 저장소에 없음). 소진되면 설문이 저절로 내려간다.
  코드 문자열이든 사람마다 다른 1회용 링크든 그대로 담아 두면 된다.
  서버는 값을 보지 않고 그대로 내준다. 배민 기프티콘은 코드 발급이
  까다로워 실제로는 링크 쪽을 쓴다. 프론트는 `http`로 시작하면 버튼으로,
  아니면 문자열로 보여준다(`web/src/SurveyCard.jsx`).
- 원장에 `survey_impression`, `survey_dismiss`(프론트)와 `survey_answer`(서버)가 쌓인다.
- 자유 입력은 200자 상한이다. 전화, 이메일, 주민번호는 서버가 지운다.

**개발자가 배포한 화면에서 확인하려면:** `DISCOUNT_SURVEY_TEST_VISITORS`에
visitorId를 콤마로 넣으면 그 id만 접속일과 전환수 조건을 건너뛴다. 1인 1회와 재고는
그대로 걸려 실사용자와 같은 경로를 지난다. 확인이 끝나면 비운다.

이 우회를 둔 이유는 다른 길이 둘 다 되돌릴 수 없어서다.

- 실제 대상자의 visitorId를 빌리면 그 사람 몫의 기프티콘이 나가고, 원장에 그 사람 이름으로 응답이 박힌다.
- 원장에 가짜 방문을 심으면 append-only라 흔적이 영구히 남는다.

**배포할 때:** 서버 `data/gifticons.yml`에 코드를 먼저 올린다. 안 올리면
남은 코드 0이라 설문이 아무에게도 안 뜬다. 그리고 이 배포에는 다른 변경을
같이 싣지 않는다. 전환율 추이가 갈릴 때 원인이 하나여야 한다.

---

## 지금 없는 것 (의도적)

규모에 안 맞아 **일부러 안 한 것들**이다. 왜 안 하는지와 뒤집을 조건은
[DEV-ENVIRONMENT.md](DEV-ENVIRONMENT.md)에 항목별로 적혀 있다.

| 없는 것 | 왜 |
|---|---|
| 인증, 인가 | 로그인 자체가 없는 서비스 |
| API 스펙 문서(Swagger) | 소비자는 우리 프론트 하나 |
| 서버 내부 캐시 | 하루 3회 갱신 소량 데이터라 이미 빠르다 |
| 쿼리 튜닝 | 234건. 메모리에 올려 순회해도 즉시 |
| 서버 APM(Sentry 등) | 로그 확인 비용보다 값어치가 낮다 |

## 알려진 약점

- **서비스 목표가 숫자로 없다.** 오류와 지연은 슬랙으로 알리지만, 가용성과 최신성이 얼마면 괜찮은지는 정하지 않았다.
- **`visitorId`는 `localStorage` 난수.** 한 사람이 여러 방문자로
  쪼개지는 방향(데이터 삭제, 시크릿창, 기기 여럿)은 못 막는다. 봇 판별도
  아직 없다.
- **수집이 하루 단위다.** 앱이 값을 바꿔도 다음 수집까지 모른다.
- **개별 배포 저장소에 직접 커밋하면 다음 미러에 조용히 지워진다.**
