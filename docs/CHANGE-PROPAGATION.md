# 변경 전파 명세

한 곳을 고치면 같이 고쳐야 하는 자리들의 목록이다. 작업 전에 여기서 내가 건드릴
자리를 찾고, 같은 줄에 적힌 나머지를 함께 고쳤는지 확인한다.

## 개념과 이름

한 곳을 고쳤는데 다른 곳이 같이 틀어지는 일을 부르는 말은 층마다 다르다. 섞어 쓰면
무엇을 고쳐야 할지가 흐려진다.

| 말 | 무엇을 가리키나 | 언제 쓰나 |
| --- | --- | --- |
| 결합(coupling) | 두 자리가 같이 움직여야 하는 관계 그 자체 | 설계를 이야기할 때 |
| 커네선스(connascence) | 결합 중에서 이름, 값, 순서, 시점으로 묶인 것 | 어떤 종류의 결합인지 가릴 때 |
| 동반 변경 묶음(co-change cluster) | 실제로 늘 같이 바뀌는 파일 묶음 | 관측된 사실을 적을 때. 이 문서의 표 한 줄 |
| 논리적 결합(logical coupling) | 코드 상 의존이 없는데도 같이 바뀌는 관계 | 의존 그래프에 안 잡히는 결합을 말할 때 |
| 폭발 반경(blast radius) | 한 변경이 닿는 범위 | 작업 전에 "어디까지 번지나"를 물을 때 |
| 변경 증폭(change amplification) | 하나를 고치려고 몇 곳을 고쳐야 하는가 | 설계가 나빠지는 정도를 잴 때 |
| 변경 영향 분석(change impact analysis) | 그 범위를 미리 재는 활동 | 작업 순서를 정할 때 |
| 이음매(seam) | 묶음을 끊을 수 있는 지점 | 묶음을 없앨 방법을 찾을 때 |

이 저장소에서 자주 나오는 커네선스는 셋이다.

- **이름의 커네선스**: 같은 칸 이름이 여러 곳에 적혀 있다. `firstCome`이 수집기, 콘솔
  스키마, API, 웹 넷에 적혀 있다.
- **값의 커네선스**: 같은 숫자가 여러 곳에 적혀 있다. 즉시 알림 창 07~22시가 서버와
  수집기 둘에 적힌 적이 있다(2026-09-24에 서버 한 곳으로 되돌렸다).
- **시점의 커네선스**: 무엇을 먼저 배포하느냐가 결과를 바꾼다. API가 웹보다 먼저다.

앞의 둘은 자동 검사로 묶을 수 있다. 셋째는 사람이 순서를 지키는 수밖에 없어서 제일
자주 틀린다.

## 이 저장소에서 실제로 난 일

표를 읽기 전에 이 넷을 본다. 전부 2026-09에 났고, 전부 고친 쪽 테스트는 초록이었다.

**선착순 표식이 사라질 뻔했다.** 웹 `bannerTag`가 문장 파싱을 버리고 `firstCome` 칸만
읽게 바뀌었다. 수집기는 여전히 그 칸을 안 쓰고 문장에만 "선착순"을 적었다. 승인했으면
선착순 배너 일곱 장에 표식이 안 붙는다. 배포 전에 제안서를 눈으로 보다가 찾았다.
- 묶음: 배너 모양(2번)
- 왜 테스트가 못 잡았나: 웹 테스트는 칸이 있는 픽스처를 썼고, 수집기 테스트는 문장만 봤다. 둘을 맞대는 자리가 없었다.
- 해결: 수집기가 칸을 채운다. 값은 전날 운영자 배너에서 읽었다.

**새벽 제안 아홉 건이 통째로 반려됐다.** 이어 쓰기가 전날 배너의 `notifyImmediately`를
물려받았는데, 즉시 알림은 07~22시에만 고를 수 있다. 05:26에 승인하니 한 건이 아니라
묶음 전부가 되돌아갔다.
- 묶음: 알림(5번)
- 왜 테스트가 못 잡았나: 수집기 테스트에 시각 개념이 없었다. 검사는 서버에 있었다.
- 해결: 등록만 잇고 즉시 발송은 안 잇는다. 창 숫자는 beggars-ops 한 곳에만 둔다.

**정렬이 풀린 채 배포됐다.** 웹을 먼저 올려서 새 웹이 옛 API 응답을 읽었다. `certainty`가
안 와서 전부 확정으로 떨어졌고 특정메뉴 쿠폰이 맨 위에 섰다. 배너 표식도 사라졌다.
- 묶음: 배포 순서(8번)
- 왜 테스트가 못 잡았나: 양쪽 다 제 저장소에서는 초록이다. 옛 응답에 새 웹을 물리는 자리가 없다.
- 해결: API 먼저, 확인 뒤 웹. 문서에 순서를 못박았다.

**콘솔이 통째로 안 떴다.** `norm()`을 모듈로 빼면서 `web/ops_norm.js`를 새로 만들었다.
배포 목록에는 넣었지만 nginx `types`에 `js`가 없어 `application/octet-stream`으로 나갔고,
모듈 스크립트는 MIME 검사가 엄격해 통째로 안 돈다. 화면은 "불러오는 중"에서 멈췄다.
- 묶음: 새 파일(9번)
- 왜 테스트가 못 잡았나: 테스트는 모듈을 import 해서 돌린다. 브라우저가 그 파일을 어떻게 받는지는 안 본다.
- 해결: `types`에 `js`를 넣었다. 배포 뒤 캡처를 봐서 찾았다.

네 건의 공통점 하나. **테스트는 묶음의 반대편을 안 본다.** 그래서 이 문서가 있다.

## 읽는 법

**끊기면 무엇이 보이나**를 꼭 읽는다. 대부분의 사고는 묶음의 절반만 고쳐서 났고,
테스트는 초록이었다. 그 칸이 "초록인데도 틀린 모습"을 적은 자리다.

---

## 1. 확실성 판정 (certainty)

무엇이 최고 할인 후보로 설 수 있는가.

| 자리 | 파일 |
| --- | --- |
| 판정 본체 | `api/.../offer/OfferComparison.java` |
| 같은 판정의 웹판 | `web/src/filters.js` (`isBestCandidate`, `comparisonAmount`, `sortingAmount`) |
| 두 쪽이 함께 읽는 판정표 | `api/src/test/resources/contracts/certainty-cases.json` (30가지) |
| 원장 표기와의 다리 | `api/.../offer/Certainty.java#fromQualifier`, 원장 값은 tracker `schema.py`의 `ALLOWED_QUALIFIERS` |

- **묶인 이유**: 정렬은 서버가, 배지는 웹이 정한다. 규칙이 하나인데 실행하는 곳이 둘이다.
- **끊기면**: 카드 순서와 "최고" 배지가 어긋난다. 특정메뉴 쿠폰뿐인 브랜드가 맨 위에 선다.
- **막는 것**: 판정표를 `BannerCertaintyContractTest`(Java)와 `filters.test.js`(JS)가 함께 읽는다. 한쪽만 고치면 깨진다.
- **줄이려면**: 웹이 서버가 계산한 값을 그대로 받으면 이 묶음이 사라진다.

## 2. 배너 모양 (banner shape)

배너 한 장이 파일에서 화면까지 가는 길.

| 자리 | 파일 |
| --- | --- |
| 만드는 쪽 | tracker `scripts/banner_routine.py` |
| 올리는 문 | beggars-ops `ops_apply.py` (`BANNER_SCHEMA`, `shape_problem`, `legacy_spec_field_problem`, `check_amount_field`). 제안 응답의 `auto.applied` 키 모양 `set:<배너 id>:<해시>`는 tracker `scripts/first_come_banner.py`가 소진일이 반영됐는지 판정할 때 읽는다. 키 모양을 바꾸면 수집기도 같이 고친다 |
| 읽는 쪽 | `api/.../banner/BannerCatalog.java`, `Banner.java`, `BannerAmount.java` |
| 문구 만드는 쪽 | `api/.../banner/BannerText.java` |
| 그리는 쪽 | `web/src/EventBanner.jsx`, `web/src/bannerTag.js` |

- **묶인 이유**: 같은 칸 이름이 다섯 저장소 위치에 적혀 있다.
- **끊기면**: 배너가 조용히 사라지거나(`toBanner`가 null), 표식이 안 붙거나, 발행이 거부된다. 셋 다 화면을 봐야 안다.
- **실제 사고**: 수집기가 `firstCome`을 안 쓰는데 웹이 그 칸만 읽게 바뀌어 선착순 표식이 사라질 뻔했다(2026-09-24). 따옴표 없는 `startsAt`을 snakeyaml이 `Date`로 만들어 배너가 통째로 버려졌다(2026-09-24).
- **막는 것**: `BannerCatalogTest`(옛 모양은 사유와 함께 dropped), ops의 검사 넷. 콘솔 `check_amount_field`는 문자열 amount를 거절한다. 콘솔이 API보다 느슨하면 승인한 배너가 dropped로 빠지고 알림이 멈춘다(2026-10-15).

## 3. 묶음 배너 (group)

2026-11-14부터 서버 묶기는 꺼져 있다(`discount.banner-group-fold`, #386). 끈 동안 `active()`와 `activeMembers()`가 같은 목록(`offerOnly` 배너만 `active()`에서 빠진다, 2026-11-30 실험)이라 이 묶음의 '접는 쪽'이 쉰다. 켜면 아래가 다시 산다.

여러 브랜드를 한 장으로 그리되 브랜드마다 오퍼를 세운다.

| 자리 | 파일 |
| --- | --- |
| 만드는 쪽 | tracker `banner_routine.propose_ce_ops`. 수집기 묶기는 꺼져 있다(`banner_ce.BANNER_GROUPING = False`, tracker #293): 선착순, 이어쓰기, 주간 행사 모두 브랜드마다 한 장이고 `group`을 달지 않는다. 스위치를 켜면 옛 동작(브랜드마다 한 장, 같은 `group`)으로 돌아간다 |
| 다시 묶는 쪽 | beggars-ops `ops_auto.assign_repeating_groups`(자동 반영), `ops_apply.regroup_plan`이 같은 날·링크·기간의 쿠팡 오픈 배너에 `group`을 붙인다. 접기가 꺼진 동안 화면에는 영향이 없다(tracker #397) |
| 접는 쪽 (스위치를 켰을 때) | `BannerCatalog.active()` (`groupAmount`가 구성원 금액을 합쳐 적는다) |
| 안 접는 쪽 | `BannerCatalog.activeMembers()` (오퍼는 여기서 난다) |
| 그리는 쪽 | `web/src/EventBanner.jsx`의 `brands`, `brandLabels` |

- **묶인 이유**: 화면은 한 장, 오퍼는 여럿이라는 두 관점이 같은 자료에서 나온다.
- **끊기면**: 구성원 금액이 다른데 대표 것 하나만 뜬다. 7,000원인 브랜드를 누른 사람이 8,000원인 줄 안다.
- **순서 주의**: 묶음 안 순서는 구성원 `priority`가 정한다. 같은 값을 주면 id 알파벳순이 되어 금액 큰 순서가 뒤집힌다.
- **읽는 쪽을 그대로 두는 이유**: `group` 없는 배너는 `active()`가 지금도 낱장으로 그린다. 수집기가 묶기를 꺼도 접는 쪽, 그리는 쪽은 고칠 것이 없다.

## 4. 최소주문 출처 (min order)

| 자리 | 파일 |
| --- | --- |
| 배민 | `banner_routine.brand_min_orders()` (export.json) + `previous_for` |
| 쿠팡이츠 | `banner_routine.ce_min_order()` (export.json, 지난 배너, 쿠폰함 원장) |
| 열린 뒤 대조 | `banner_routine.verify_opened_min_orders()` |

- **묶인 이유**: 같은 숫자를 세 곳이 서로 다른 근거로 안다.
- **원칙**: 지어내지 않는다. 모르면 비우고 화면이 "최소주문 미확인"으로 뜬다.
- **끊기면**: 틀린 문턱이 화면에 뜬다. 없는 것보다 나쁘다.

## 5. 알림 (notification)

| 자리 | 파일 |
| --- | --- |
| 칸을 붙이는 쪽 | tracker `banner_routine.carry_over_open_banners` (`notify`만 잇는다) |
| 창을 재는 쪽 | beggars-ops `ops_apply.check_notification_fields` (07:00~22:00) |
| 보내는 쪽 | `api/.../push/NewOfferNotificationService.java`(새 오퍼 하루 한 건). 배너 쪽 `BannerNotificationService`는 상태만 적고 보내지 않는다(#539) |
| 상태 | 서버 `data/push-state.json` |

- **묶인 이유**: `notify`와 `notifyImmediately`가 한 칸처럼 보이지만 성격이 다르다.
- **끊기면**: 즉시 발송을 기계가 이으면 새벽 실행 제안이 **통째로** 반려된다. 한 건이 아니라 묶음 전부다(2026-09-24 05:26, 아홉 건).
- **규칙**: 창 숫자(07:00~22:00)는 beggars-ops `check_notification_fields` 한 곳에만 둔다. 서버는 배너 알림을 보내지 않아 창 값을 갖지 않는다(#539). 언제 보낼지는 사람이 정한다.

## 6. 화면에 나가는 글자 (copy)

| 자리 | 파일 |
| --- | --- |
| 규칙 | `docs/COPY-STYLE.md` |
| 원장 검사 | tracker `schema.validate_record(..., user_facing_copy=True)` |
| 배너 검사 | beggars-ops `ops_apply.COPY_FIELDS`, `COPY_FORBIDDEN` |
| 만드는 쪽 | `api/.../banner/BannerText.java` |
| 라벨 | `web/src/platforms.js` (`OWN_LABEL`, `MEMBERSHIP_LABEL`) |

- **규칙**: 새 문구는 세션이 정하지 않는다. 넣는 것이 맞는지, 어떤 문구인지 개발자에게 묻는다.
- **끊기면**: 수집기 말("확인", "미확인", "판독")이 사용자 화면에 샌다. 2026-09-03, 09-07, 09-18에 실제로 났다.

## 7. 행동 이벤트 (analytics)

| 자리 | 파일 |
| --- | --- |
| 쏘는 쪽 | `web/src/**` 의 `track(...)` |
| 받는 쪽 | `api/.../analytics/EventController.java`의 `ALLOWED_EVENTS` |
| 대조 | `web/scripts/verify-analytics-event-contract.mjs` |

- **끊기면**: 새 이벤트가 조용히 버려진다. 화면은 멀쩡하고 수치만 안 쌓인다.
- **막는 것**: 대조 스크립트가 양쪽 목록을 맞댄다. 빠진 쪽도 남는 쪽도 잡는다.

## 8. 저장소 경계와 배포 순서

| 무엇 | 어디로 | 언제 |
| --- | --- | --- |
| `mono/api` | `nn98/delivery-discount-api` | main 푸시 시 미러 |
| `mono/web` | `nn98/delivery-discount-web` → Vercel | main 푸시 시 미러 |
| beggars-ops | 서버 직접(Actions) | main 푸시 시 |
| tracker | 배포 없음. 미니PC에서 돈다 | |

- **순서**: API가 먼저, 웹이 나중. 반대로 하면 새 웹이 옛 응답을 읽어 정렬이 풀리고 배너 표식이 사라진다(2026-09-24 실측).
- **배포 알림**: 문구 `api/deploy/prod/deploy_message.py` ↔ 종료 코드 `stage_deploy.py` ↔ 미러 `deploy.yml`. 앞 둘은 `test_deploy_message.py`가 키 집합으로 대조한다. `deploy.yml` 정본은 mono `api/.github/workflows/deploy.yml`이고 미러가 복사한다. 배포 저장소에는 사람이 커밋하지 않는다. 배포 파일도 mono에서 고친다. 셋을 한 커밋에서 같이 고친다. 종료 코드와 `deploy.yml`을 맞대는 시험은 아직 없다(후속 후보).
- **tracker와 mono는 별도 저장소다.** 둘 다 푸시해야 한다.
- **쿠팡이츠 공유 링크 두 자리**: `web/src/offerLink.js`의 `COUPANGEATS_LINK` ↔ `web/src/offerChip.snapshot.json`의 `wow` 링크 ↔ 수집 3단계가 읽는 수집 PC의 mono 사본. 허브는 주 중간에도 바뀔 수 있고 `check`는 이번 주(월~일) 날짜 키를 받는다(설계 533). 끊기면 수집 3단계가 지난주 허브로 풀려 실패하고 웹 쿠팡이츠 링크가 지난주 허브로 간다(2026-11-02). 두 자리는 `scripts/coupangeats_link.py replace`로 한 번에 바꾸고, 어긋나면 `offerChip.test.js`가 빨개진다(설계 227).
- **mono는 tracker의 코드를 싣지 않는다**(ADR-002). `mono/tracker/`에는 README만 있다.
- **웹 변경은 프리뷰 먼저**: 브랜치 → mono `preview/<이름>` push(CI가 미러로 옮긴다. 미러에 직접 push하지 않는다) → Vercel → 승인 → main. 360px로 찍어 본다. 절차는 [`WORKFLOW.md`](WORKFLOW.md) §3-3.

## 9. 새 파일을 더할 때

- `mono/docs/PROJECT-STRUCTURE.md`를 다시 만든다(`python scripts/generate_project_structure.py`). 안 하면 푸시 훅이 막는다.
- `web/src/*.test.js`는 `web/package.json`의 `test` 사슬에 넣는다. 안 넣으면 안 돌고, 안 도는 줄도 모른다.
- beggars-ops `web/`에 파일을 더하면 배포 목록 두 곳(`.github/workflows/deploy.yml`, `deploy/push.sh`)에 같이 넣는다. 빠지면 콘솔이 통째로 안 뜬다.
- `/ops/` 아래 새 확장자는 nginx `types`에 넣는다. 없으면 `application/octet-stream`으로 나가고 모듈 스크립트는 MIME 검사에 걸려 안 돈다(2026-09-24).

## 10. 설문 설정 (survey settings)

| 자리 | 파일 |
| --- | --- |
| 정본 | 서버 `survey-settings.json` (`api/.../analytics/SurveySettings.java`가 읽고 쓴다). 파일이 없을 때의 기본값은 `application.yml`의 `discount.survey.*` |
| 판정 | `SurveyService.qualifies`가 `settings.current()`를 요청마다 읽는다. `SurveyEligibility.qualifies`, `recentAndLong`, `audience`가 같은 문턱을 쓴다 |
| 쓰는 길 | `SurveyAdminController` (`/api/admin/survey-settings`), 인증 `web/OpsAuth.java`, CORS `WebConfig` |
| 응답 모양 계약 | `api/src/test/resources/contracts/survey-settings-response.json` ↔ beggars-ops 콘솔 "설문" 카드와 그 테스트 |
| 경로와 헤더 | beggars-ops `deploy/nginx-delivery-discount-api.conf`가 `/api/admin/`에 `X-Ops-Authenticated`, `X-Ops-User`를 붙인다 |

- **묶인 이유**: 칸 이름 다섯이 설정 파일, API 응답, 콘솔 화면 셋에 적힌다(이름의 커네선스).
- **끊기면**: API만 칸을 바꾸면 콘솔 카드가 빈 칸을 보여 주거나 저장이 400이다. 콘솔이 먼저 나가면 카드가 404를 받는다. 테스트는 각자 저장소에서 초록이다.
- **막는 것**: `SurveyAdminControllerTest.getResponseHasTheContractKeys`가 응답 키 집합을 계약 파일에 맞댄다. 콘솔 테스트가 같은 예시 응답을 읽는다.
- **순서**: API 먼저(파일이 없으면 환경변수라 동작이 그대로다), 그다음 beggars-ops의 Nginx와 카드(8번).
- **규칙**: 깨진 설정 파일은 닫힘이다. 환경변수로 메우지 않는다. 파일 하나만 정본이다.

## 11. 구조화 조건 어휘 (qualifiers)

오퍼와 구간(`tiers[]`)에 붙는 조건 말("첫 주문", "월 1회", "선착순" 등)의 목록.

| 자리 | 파일 |
| --- | --- |
| 계약 정본 | `api/src/test/resources/contracts/offer-cases.json` (`qualifierVocabulary`, `tierQualifierVocabulary`) |
| tracker 사본 | tracker `contracts/offer-cases.json` (정본의 바이트 동일 사본. `schema.KNOWN_QUALIFIERS`, `KNOWN_TIER_QUALIFIERS`가 여기서 읽는다, tracker #317) |
| 웹 어휘 | `web/src/` 오퍼 계약 어휘(`offerContract.test.js`가 정본과 맞댄다) |

- **묶인 이유**: 수집기가 만드는 말과 웹이 그리는 말이 같은 목록이어야 한다. 정의는 정본 하나이고 tracker는 사본을 읽는다.
- **끊기면**: 사본이 정본과 다르면 tracker 시험(`tests/test_contract_copy.py`, 바이트 비교)이 실패한다. 웹이 계약과 다르면 웹 `offerContract.test.js`가 실패한다. 정본만 고치고 사본 복사를 빠뜨리면 tracker CI에서야 알게 된다.
- **막는 것**: 위 두 시험.
- **순서**: 계약 정본 → tracker 사본 복사(`cp`, 바이트 그대로) → 웹. 플랫폼 키(`platforms.json`)도 같은 방식으로 tracker `contracts/platforms.json` 사본을 둔다(tracker #356).

## 12. 실행 상태 파일 (run status)

예약 실행 한 회차의 현황이 수집 PC에서 콘솔까지 가는 길. 칸을 더하거나 이름, `status` 값을 바꾸면 네 자리를 같이 본다.

| 자리 | 파일 |
| --- | --- |
| 쓰는 쪽 | tracker `capture/ops.py`(회차 현황 `state.json`, 다른 폰 넘김 `steps.<단계>.handoffs`, tracker #872, 단계 세부 진행 `steps.<단계>.sub`(세부 번호, 세부 수, 이름, 시각, 진행 개수)와 세부 기록 없이 끝난 표시 `sub_missing`, tracker #899), `capture/rerun.py`(회차 밖 재실행의 `reruns`와 색인의 `rerun_ok`, tracker #842), `capture/fleet/events.py`(폰별 요약 `fleet.<시리얼>.pool`, 회차 도중 투입과 제거, tracker #844) |
| 올리는 쪽 | tracker `capture/ops_upload.py`(서버 `state.json`, `runs/<run_id>.json`, `runs/index.json`) |
| 보이는 쪽 | beggars-ops `web/console.js`(`runs()`의 최근 회차 표, 폰 탭), tracker `scripts/status.py`(CLI) |
| 판정하는 쪽 | tracker `scripts/check_routine.py`(`fold_reruns`가 통합 로그의 `rerun_of=` 구획을 원 회차에 붙인다) |

아래 칸은 쓰는 쪽과 읽는 쪽을 칸마다 적는다. "없음"은 2026-12-23에 콘솔 main과 tracker 코드를 찾아 읽는 자리가 없었다는 뜻이다.

| 칸 | 뜻 | 쓰는 쪽 | 읽는 쪽 |
| --- | --- | --- | --- |
| `steps.<단계>.helper_spans` | 도우미 폰마다 실제로 일한 구간(`from`, `to`). 4a, 4c, 4d, 3b, 3c만 쓴다(tracker #448, #984) | tracker `capture/ops.py`(`_helper_span`). 폰이 일을 집고 놓을 때 찍는 `helper_mark` 줄을 읽는다 | 콘솔 `timelineLanes`(폰 탭 타임라인의 도우미 막대) |
| `steps.<단계>.conn` | `{시리얼: 원래 연결 이름}`. 시리얼로 바꾼 폰이 있을 때만 생긴다(tracker #953) | tracker `capture/ops.py`(`_conns`). 서버로 올리는 사본에는 무선 주소가 빠진다(tracker PR #1074, 2026-12-24). 수집 PC의 로컬 파일에는 그대로 있다 | 없음 |
| `fleet.<시리얼>.conns` | 이 시리얼 항목에 합친 무선 주소 목록(tracker #953) | tracker `capture/fleet/events.py`(`with_registry`). 서버로 올리는 사본에는 무선 주소가 빠진다(tracker PR #1074, 2026-12-24). 수집 PC의 로컬 파일에는 그대로 있다 | 없음 |
| `fleet.<시리얼>.temp.carried` | 이번 회차에 온도 기록이 없어 같은 날 앞 회차 값을 가져왔을 때 그 회차의 run_id(tracker #953) | tracker `capture/fleet/events.py`(`_carried_temp`) | 없음(`temp`도 없음) |
| `fleet.<시리얼>.device`, `accounts` | 폰 대장의 id와 이름, 앱별 계정과 등급. 수집 주소는 안 싣는다(tracker #939) | tracker `capture/fleet/events.py`(`with_registry`) | 없음 |
| `fleet.<시리얼>.registry` | `ok`는 대장에 있는 폰, `unknown`은 대장에 없는 시리얼. 칸이 없으면 대장을 못 읽었거나 칸이 생기기 전 기록이다(tracker #939) | tracker `capture/fleet/events.py`(`with_registry`) | 없음 |
| `fleet.<시리얼>.trial` | 수집 시험이 이 폰을 잡고 있다(`label`, `since`, `test`). 시험이 끝나면 지운다 | tracker `capture/trial_status.py` | 콘솔 폰 탭과 폰 카드("시험 중") |
| `idle.<시리얼>` | 폰이 쉬는 이유(`since`, `reason`). 칸이 없으면 옛 회차, 빈 `{}`는 쉬는 폰 없음(tracker #1010) | tracker `capture/ops.py`(`idle`) | 콘솔 폰 탭 |

- **묶인 이유**: 같은 칸 이름(`steps.<단계>.status`, `serial`, `fail`, `reruns`, `rerun_ok`, `handoffs`, `sub`, `sub_missing`, `helper_spans`, `fleet.<시리얼>.pool`)이 쓰는 쪽과 콘솔, CLI에 적힌다(이름의 커네선스). 판정기는 파일이 아니라 통합 로그 머리줄로 같은 사실을 따로 안다.
- **이름만 같은 칸**: 콘솔 폰 대장 카드(`ledgerHtml`)도 `device`, `accounts`, `registry`, `temp`를 읽지만 이 파일의 칸이 아니다. tracker `capture/fleet/snapshot.py`가 따로 올리는 폰 현황 파일이고 모양도 다르다. 한쪽을 고쳐도 다른 쪽은 안 바뀐다.
- **끊기면**: 쓰는 쪽만 바뀌면 콘솔과 CLI가 옛 칸만 읽어 조용히 틀린다. 콘솔은 `reruns`, `rerun_ok`, `handoffs`를 읽어 "실패 → 다시 성공"으로 그리고(beggars-ops #189), 폰 탭은 `fleet.<시리얼>.pool`을 읽어 도중 투입과 제거를 보인다(beggars-ops #190). 쓰는 쪽이 이 칸 이름을 바꾸면 콘솔은 다시 성공한 회차를 실패(❌)로 그린다. `helper_spans`가 빠지면 콘솔은 도우미 폰이 단계 내내 일한 것처럼 그린다. CLI `scripts/status.py`는 `reruns`, `rerun_ok`(다시 성공 표시, tracker #894), `sub`(세부 진행 `(i/n 이름)`, tracker #902), `handoffs`(넘김 횟수와 원인), `fleet.<시리얼>.pool`(폰 풀 한 줄, 둘 다 tracker #925)을 읽는다. 판정기만 바뀌면 판정 보고와 콘솔이 같은 회차를 다르게 말한다. 테스트는 각자 저장소에서 초록이다.
- **막는 것**: tracker `tests/test_ops.py`, `tests/test_check_routine.py`, `tests/test_run_routine_rerun.py`, `tests/test_status.py`, 칸 표의 것은 `tests/test_ops_helper_spans.py`, `tests/test_fleet_events_registry.py`, `tests/test_issue952_worker_temp_wireless.py`. tracker 안쪽만 보고 콘솔과 맞대는 시험은 없다.
- **순서**: 쓰는 쪽은 칸을 덧붙이기만 한다(원 단계 `status`는 그대로 둔다). 그래야 새 칸을 모르는 읽는 쪽이 옛 표시를 유지한다.
- **예외 하나**: `steps.<단계>.serial`은 이름은 그대로인데 값이 바뀌었다. 무선으로 붙은 폰은 접속 주소가 적혔는데 tracker #953부터 대장 시리얼이 적히고, 원래 주소는 `steps.<단계>.conn`에 남는다. `helpers`, `handoffs[].serial`, 맨 위 `devices`도 같이 바뀌었다. 보관된 옛 회차에는 주소가 남아 있어 콘솔은 `phones[].wireless`로 주소를 시리얼로 바꿔 읽는다(`phoneBase`의 `canon`). 이 변환을 지우면 옛 회차에서 한 폰이 두 줄로 갈릴 수 있다.

## 13. 쿠팡이츠 선착순 하루 목록 (first-come day list)

그날 쿠팡이츠 허브에서 본 선착순 카드를 회차끼리 이어 주는 파일. 하루에 하나이고 수집 PC에만 있다.

| 자리 | 파일 |
| --- | --- |
| 쓰는 쪽 | tracker `scripts/coupangeats_weekly.py` 하나. 3단계(`--write`)만 쓴다(경로 `firstcome_day_path`, 합치기 `merge_firstcome_day`) |
| 이어 읽는 쪽 | 같은 파일의 3단계(`read_firstcome_day`)와 3w(`earlier_firstcome`). 열린 뒤 상태 줄이 사라진 카드를 선착순으로 되돌린다(`mark_opened_firstcome`) |
| 읽는 쪽 | tracker `scripts/build_ce_couponbox_records.py`(5b, `first_come_offers`), `scripts/claim_coupangeats.py`(발급 시험, `targets`), `scripts/coupangeats_soldout_bot.py`(소진 봇, `targets`) |

- **묶인 이유**: 파일 경로와 칸 이름(`brand`, `amount`, `opens_at`)을 네 파일이 각자 적는다(이름의 커네선스). `sold_out`은 쓰는 쪽과 5b만 안다.
- **합치는 규칙**: 브랜드 키와 금액이 같으면 한 항목이다. 이번 회차에 안 보인 앞 항목도 지우지 않는다. `opens_at`은 이번에 읽은 값이 먼저고, 못 읽었으면 앞 값을 지킨다. `sold_out`은 이번이든 앞이든 한 번 참이면 그날은 참이고, 참일 때만 칸이 있다(tracker #908, #972).
- **끊기면**: 5b가 선착순 쿠폰을 못 알아보고 "뽑기 결과"로 적는다(2026-09-30, 9건). 소진 봇은 `opens_at`을 못 읽은 카드를 대상에서 조용히 빼고 소진을 확인하지 않는다. 합치지 않고 덮어쓰면 여는 시각 뒤 회차가 앞 목록을 지워, 셋이 함께 근거를 잃는다.
- **막는 것**: tracker `tests/test_coupangeats_opened_firstcome.py`(합치는 규칙), `tests/test_build_ce_couponbox_records.py`(5b). 발급 시험과 소진 봇이 이 파일을 읽는 자리를 보는 시험은 없다.
- **순서**: 칸은 덧붙이기만 한다. 이름이나 경로를 바꾸면 네 파일을 한 번에 고친다.

## 14. 오퍼 병합 (offer merge)

같은 (앱, 브랜드)에 오퍼가 둘 이상일 때 어느 쪽을 남기고 진 쪽의 상세를 얼마나 옮기는가.

| 자리 | 파일 |
| --- | --- |
| 수집 쪽 | tracker `store._prefer`, 옮기는 칸 목록은 `store.MERGEABLE_DETAIL` |
| 서버 쪽 | `api/.../offer/Offer.java`의 `preferredOver`, `withDetailFrom` |
| 만료 구간을 거르는 자리(수집) | 병합 안. `store._expired_before`, `_live_tiers`가 진 쪽 구간을 뺀다. 쿠팡이츠만, 이긴 쪽 수집일 기준(tracker #906) |
| 만료 구간을 거르는 자리(서버) | 병합 전. `BrandComparisonService.compare`가 `isExpired`인 기록을 건너뛰고 `Offer.from`이 `liveTiers`만 담는다. 모든 앱, 요청한 날 기준 |

- **묶인 이유**: 같은 규칙을 두 저장소가 따로 구현한다. 확정이 먼저, 그다음 늦은 캡처, 캡처 시각이 같으면 큰 금액이고, 상세는 금액이 같거나 한쪽을 모를 때만 옮긴다. 수집 쪽에는 제외, 보류, 소진 판단과 같은 날 다른 자리 규칙이, 서버 쪽에는 배너 규칙이 더 있다.
- **거르는 자리는 맞추지 않는다**: 서버는 지난 구간을 병합 전에 이미 뺐으므로 `withDetailFrom`에 만료 검사를 더하지 않는다(#534).
- **끊기면**: 같은 원장이 어느 쪽을 거치느냐에 따라 다른 결과를 낸다. 한쪽이 상세를 버리면 카드에서 최소주문과 조건이 사라진다([ADR-006](../api/docs/decisions/ADR-006-dedup-merges-loser-detail.md)). 서버가 거르기를 병합 뒤로 미루면 지난 오퍼가 이긴 다음 빠지면서 살아 있는 오퍼까지 사라진다([ADR-008](../api/docs/decisions/ADR-008-drop-expired-offers-at-request-time.md)).
- **막는 것**: 각자 시험뿐이다. tracker `tests/test_store.py`, `tests/test_same_day_other_source.py`, `tests/test_ce_store_benefits_parse.py`(지난 구간), 서버 `OfferRecordTest`, `OfferConvergenceTest`, `BrandComparisonServiceTest`(지난 오퍼). 두 쪽을 맞대는 계약 파일은 없다.

## 15. 워크플로 댓글 입력 권한 판정 (workflow comment filter)

세션 입력에 넣을 댓글과 리뷰 작성자를 어떤 기준으로 거르는가.

| 자리 | 파일 |
| --- | --- |
| 반영 | `.github/workflows/wf-reflect.yml` "지적 입력 준비"(스레드, PR 댓글, 리뷰 본문) |
| 설계, 구현 | `wf-design.yml` "입력 준비", `wf-implement.yml` "이슈 입력 준비" |
| 리뷰, 요약 | `wf-review.yml` "리뷰 입력 준비", `wf-summary.yml` "요약 입력 준비" |

- **묶인 이유**: 다섯 파일이 같은 셸 조각(작성자별 `collaborators/<이름>/permission`이 admin, write인 사람만 허용)을 복사해 쓴다. `author_association`은 워크플로 토큰에서 조직 구성원이 다르게 나와 쓰지 않는다(#562).
- 세션 인계 댓글은 권한자에 더해 `claude[bot]`을 예외로 받는다(리뷰, 반영의 "마지막 `인계:`", 로컬 구현 인계는 사람 계정이다). 구현의 "마지막 `인계:`"와 반영의 `반영:`은 `claude[bot]`만 받는다. 설계, 요약은 받지 않는다(#607).
- 결과 댓글(`wf-result-comment.yml`)의 "남은 리뷰 지적"은 자동 리뷰를 읽으므로, 호출자 `result-comment.yml`의 `workflow_run` 목록에 `review-session`이 있어야 리뷰 뒤에 다시 쓰인다. tracker 호출자도 같다(#607).
- 리뷰 둘째 줄 `결함 A, 시험 B, 문서 C`(합이 첫 줄 건수와 같을 때만 보임)는 `wf-review.yml` 지시문과 `wf-approve.yml` 보류 댓글, `wf-result-comment.yml` "남은 리뷰 지적"의 계약이다. 첫 줄만 판정에 쓰고 둘째 줄은 보이기만 한다(#620).
- 결과 댓글은 PR head와 `commit_id`가 같은 리뷰만 센다. `wf-review.yml` 리뷰 등록은 이벤트 커밋이 아니라 diff를 받을 때의 head에 등록해야 한다. 한쪽만 바꾸면 '리뷰 없음'으로 보인다(#607). 세션이 근거로 여는 저장소 파일도 같은 커밋으로 체크아웃한다.
- 자동 리뷰의 첫 줄(`리뷰: 지적 없음`)과 작성자(`github-actions[bot]`), `commit_id`는 결과 댓글과 `wf-approve.yml`의 병합 보류가 같이 읽는다. `wf-review.yml`이 꼴을 바꾸면 `/approve`가 늘 한 번 보류된다.
- `wf-review.yml` "앞 리뷰 입력 준비"(재리뷰, #622)도 같은 조건(작성자, 첫 줄 `리뷰: `)으로 앞 리뷰를 고른다(가장 늦은 것 하나). 고르기 조건을 바꾸면 세 곳을 같이 본다. 변경분(`delta.diff`)은 base 브랜치와 견준 앞 커밋과 지금 커밋의 파일 목록을 합쳐 한정한다. 체크아웃의 `fetch-depth: 0`을 줄이면 이 목록을 못 만들어 늘 전체 리뷰가 된다.
- **끊기면**: 한 곳만 `author_association`으로 남으면 권한자의 댓글이 그 단계 세션에서만 조용히 빠진다.
- **막는 것**: `grep -rn author_association .github`이 0건이어야 한다. 리뷰 등록의 `commit_id`와 줄 댓글 거부 시 요약 재등록은 `scripts/test_wf_shell_steps.py`(`ReviewPostTest`)가 본다.

## 16. 창 깨우기 결과 줄 (scrcpy wake line)

창 깨우기 스크립트가 찍는 마지막 줄을 파서가 읽는다. 두 저장소 밖(tracker)에 있는 묶음이라 여기에는 자리만 적는다.

| 자리 | 파일 |
| --- | --- |
| 출력하는 쪽 | tracker `scripts/scrcpy_wake.ps1`의 마지막 줄 `handle=<0|1> waited=<초> exited=<0|1>` |
| 읽는 쪽 | tracker `capture/fleet/strategy.py` |

- **묶인 이유**: 줄의 칸 이름과 순서를 두 파일이 각자 적는다(이름의 커네선스).
- **끊기면**: 파서가 줄을 못 읽어 깨우기 경로가 `new_noline`으로 남는다.
- **막는 것**: tracker `tests/test_fleet_strategy_wake.py`, `tests/test_scrcpy_wake_script.py`. 실제 출력과 파서를 맞대는 시험은 없다.

## 17. 세션 뒤 origin 주소 되돌림 (session origin restore)

세션 액션(`claude-code-action`)이 `origin` 주소를 바꿔 두면 다음 checkout이 작업 폴더를 지우고 새로 받는다(#567).

| 자리 | 파일 |
| --- | --- |
| 두 번째 checkout 앞과 잡 끝, 둘 다 | `.github/workflows/wf-design.yml`, `wf-implement.yml`, `wf-reflect.yml` |
| 잡 끝 | `.github/workflows/wf-review.yml`, `wf-summary.yml`, `wf-followups.yml` |

- **묶인 이유**: 여섯 파일이 같은 단계(`origin 주소 되돌리기`, `if: always()`, `git remote set-url origin "$GITHUB_SERVER_URL/$GITHUB_REPOSITORY"`)를 복사해 쓴다. 세션 액션을 부르는 워크플로를 더하면 같은 단계를 잡 끝에 넣는다.
- **끊기면**: 세션 다음 작업의 checkout이 3~5분을 쓰고 로그에 `Deleting the contents of`가 찍힌다. 그사이 WSL 파일 캐시가 쌓여 PC 메모리도 모자란다.
- **막는 것**: 없다. 확인은 `grep -c "origin 주소 되돌리기" .github/workflows/wf-*.yml`이 design, implement, reflect는 2, review, summary, followups는 1이어야 한다.

## 18. 실패한 세션의 커밋 push (push on failure)

세션이 턴 한도 등으로 실패해도 만든 커밋을 브랜치에 올린다(#566, #570). 취소(사람 취소, 시간 초과)는 올리지 않고, PR은 성공한 실행에서만 만든다.

| 자리 | 파일 |
| --- | --- |
| "세션 커밋 보관", 두 번째 checkout, push 단계 | `.github/workflows/wf-design.yml`, `wf-implement.yml`, `wf-reflect.yml` |

- **묶인 이유**: 세 단계 중 하나라도 `!cancelled()`가 빠지면 뒤가 건너뛰어져 커밋이 artifact로만 남는다.
- **막는 것**: `scripts/test_wf_shell_steps.py`(`IfConditionTest`는 keep, 두 번째 checkout, push의 `!cancelled()`와 "초안 PR 만들기"에 없음을, `KeepCommitsTest`와 `PushTest`는 보관과 push 본문의 실패 경로를 본다). 이 파일은 CI가 돌리지 않으니 워크플로를 고친 사람이 손으로 돌린다(`python3 -m unittest scripts/test_wf_shell_steps.py`, jq 필요).

## 19. 배포 로그 문구 (deploy log lines)

수집기의 회차 로그에 찍힌 문구를 판정과 집계가 다시 읽는다. 모두 tracker 안에 있는 묶음이라 여기에는 자리만 적는다.

| 자리 | 파일 |
| --- | --- |
| 8단계 머리줄 `-- 8)`을 찍는 쪽 | tracker `scripts/run_routine.py` |
| `올리지 않는다 — 배포 가드가 막았다`를 찍는 쪽 | tracker `scripts/deploy_export.py` |
| `서버가 읽은 오퍼 N건, 올린 오퍼 N건. 맞지 않는다`를 찍는 쪽 | tracker `scripts/banner_server.py` |
| 읽는 쪽 | tracker `scripts/check_routine.py`(8단계 판정), `scripts/safeguard_measure.py`(걸린 횟수 집계) |

- **묶인 이유**: 찍는 문구와 찾는 문구를 파일마다 따로 적는다.
- **끊기면**: 배포가 막힌 날도 집계에는 0번으로 나온다. 8단계 머리줄이 바뀌면 돈 날도 "8단계 흔적 없음"이 된다.
- **막는 것**: tracker `tests/test_safeguard_measure.py`. 시험이 적어 둔 문구로 읽는 쪽을 보므로, 찍는 쪽만 바뀌면 못 잡는다.

## 20. 세션 실패 댓글의 까닭 줄 (session failure reason lines)

구현, 반영 세션이 실패하면 댓글에 커밋 안 된 파일 수와 거절된 도구 이름, 대상 파일 이름을 적는다(#605). 두 워크플로가 같은 단계를 복사해 쓴다.

| 자리 | 파일 |
| --- | --- |
| "세션 커밋 보관"의 `dirty`, "거부된 도구와 턴 수"의 `denied`, `read`, "실패하면 blocked 라벨과 원인 댓글"의 `DIRTY`, `DENIED`, `DENIED_READ` | `.github/workflows/wf-implement.yml`, `wf-reflect.yml` |

- **묶인 이유**: 한쪽만 고치면 구현 댓글과 반영 댓글 중 한쪽에서만 까닭이 빠진다.
- **끊기면**: 실패 댓글에 `커밋 안 된 파일:`, `거절된 도구:` 줄이 없거나 `모름`으로만 나온다. `read=1` 조건이 jq 종료 코드만 보면, result 항목이 없는 파일에서도 `없음`이 찍혀 미관측이 0으로 보인다.
- **막는 것**: 보관 단계의 `dirty`, `n` 출력과 실패 댓글의 "올렸다" 문장 조건(`PUSH_OK`)은 `scripts/test_wf_shell_steps.py`(`KeepCommitsTest`, `FailCommentPushTest`)가 본다. 그 값을 실패 댓글 단계로 넘기는 env 연결(`steps.push.outcome`, `steps.keep.outputs.n`, `steps.keep.outputs.dirty`)과 두 단계의 `id: keep`, `id: push`는 `FailCommentWiringTest`가 본다. `denied`, `read`는 없다. 확인은 `grep -c 'DENIED' .github/workflows/wf-implement.yml .github/workflows/wf-reflect.yml`이 같은 값이어야 한다. `read=1` 앞의 `jq -e 'any(.[]; .type == "result" and ...` 조건도 두 파일이 같아야 한다.

## 21. 로컬 전용 설계 판별 (local-only design)

설계 문서의 `## 만지는 경로` 절에 `.claude/agents/` 경로가 있으면 클라우드에서 구현하지 않는다. 클라우드 세션은 그 폴더를 고치지 못한다.

| 자리 | 파일 |
| --- | --- |
| 클라우드가 물러나는 쪽 | `.github/workflows/wf-implement.yml` "로컬 전용 설계인지 확인"(tracker에서만 돈다) |
| 줄에서 꺼내 사람에게 넘기는 쪽 | tracker `scripts/local_implement.py`의 `spec_paths`, `touches_agents`, `dequeue`, `handoff_human`(`local-queue`를 떼고 `human`을 단다. 구현 창은 띄우지 않는다) |

- **묶인 이유**: 같은 판별 규칙(절 제목, 경로 줄의 꼴)과 라벨 약속(`local`, `local-queue`)을 두 저장소가 따로 구현한다.
- **끊기면**: 클라우드가 커밋 없이 끝나거나, 물러났는데 사람에게 넘기는 곳이 없어 이슈가 멈춘다.
- **막는 것**: 각자 시험뿐이다. `scripts/test_wf_shell_steps.py`, tracker `tests/test_local_implement.py`.

## 22. 검사 작업 이름과 `/approve`의 필수 검사 (check job names)

`/approve`는 PR이 바꾼 경로를 보고 어떤 검사가 성공해야 하는지 정한다(#623).

| 자리 | 파일 |
| --- | --- |
| 작업 id(check run 이름) | `.github/workflows/check-api.yml`의 `check-api`, `check-web.yml`의 `check-web`. 구조 검사 `check-project-structure.yml`의 `check`는 그대로다 |
| 요구하는 쪽 | `.github/workflows/wf-approve.yml`의 `required=`(`api/`면 `check-api`, `web/`이면 `check-web`)와 `VERDICT_JQ`의 `missing` |
| 웹이 읽는 api 파일 | `check-web.yml`의 두 `paths` ↔ `web/`의 `apiFile(...)`, `new URL('../../api/...')` 읽기 |

- **묶인 이유**: 이름 두 개를 작업 id와 판정이 각자 적는다(이름의 커네선스). 경로 목록은 시험이 읽는 파일과 맞아야 한다.
- **끊기면**: 작업 id를 바꾸면 모든 `/approve`가 "필요한 검사가 없거나 성공하지 않았다"로 멈춘다. 웹 시험이 새 api 파일을 읽기 시작하는데 `paths`에 없으면 API만 바꾼 PR에서 웹 계약 시험이 안 돌고 초록 없이 병합된다.
- **막는 것**: `scripts/test_wf_approve_verdict.py`(`RequiredChecksTest`, 요구 이름 계산과 missing 판정), `scripts/test_check_web_paths.py`(빠진 쪽, 남는 쪽, 0건 양성 신호, `web/` 아래 모든 js 계열 파일에서 `apiFile(...)`와 `new URL('../../api/...')`가 아닌 꼴로 api를 가리키는 줄). 작업 이름과 요구 이름은 `scripts/test_wf_approve_verdict.py`(`JobNameTest`)가 맞대고, 셸 단계째 판정(missing 안내, 파일 목록 실패나 빈 출력이면 단계 실패)은 `scripts/test_wf_approve_hold.py`(`RequiredCheckShellTest`)가 본다.
- **순서**: 이름을 바꾸기 전에 연 PR은 `main`을 합쳐 검사를 다시 돌려야 `/approve`가 병합한다.

## 23. 푸시와 기프티콘 경로 (push and gifticon paths)

푸시 발송과 기프티콘 지급 코드를 바꾼 PR은 자동으로 병합하지 않고 사람이 병합한다.

| 자리 | 파일 |
| --- | --- |
| 막을 코드 | `api/src/main/java/com/discounttracker/`의 `push/`, `web/Push*`, `analytics/`의 `Gifticon*`, `Survey*`, `Pmf*` |
| 경로로 가르는 쪽 | tracker `scripts/local_implement.py`의 `SENSITIVE_MONO` |

- **묶인 이유**: 패키지 경로와 파일 이름 앞머리를 두 저장소가 따로 적는다.
- **끊기면**: 패키지를 옮기거나 다른 이름으로 파일을 더하면 그 PR이 판정에서 빠져 사람 확인 없이 병합될 수 있다. 오류는 나지 않는다.
- **막는 것**: 경로가 바뀐 것을 잡는 시험은 없다. 경로를 옮기거나 새 이름을 쓰는 PR에서 `SENSITIVE_MONO`를 먼저 고친다.

## 24. 구현 작업 폴더의 이름과 정리 명령 (implementation worktree names)

로컬 구현 창은 작업 폴더를 정해진 이름으로 만들고, 정리 명령은 그 이름만 보고 끝난 폴더를 찾는다.

| 자리 | 파일 |
| --- | --- |
| 이름을 짓는 쪽 | tracker `scripts/local_implement.py`의 `_run`(`wt-impl-<저장소 키>-<이슈 번호>`, 옆에 `.issue.md`, `.pr-update.md`, `.pr-title.txt`, `.comment.md`) |
| 이름으로 찾는 쪽 | tracker `scripts/weekly_reset.py`의 `impl_dirs`(같은 이름 식을 정규식으로 다시 적는다)와 옆 파일을 저장하는 단계 |

- **묶인 이유**: 이름 식을 두 스크립트가 따로 적는다(이름의 커네선스).
- **끊기면**: 정리가 오류 없이 0개를 찾는다. 폴더가 계속 쌓여도 알림에는 지울 것이 없다고만 나온다.
- **막는 것**: 두 이름 식을 맞대는 시험은 없다. tracker `tests/test_weekly_reset.py`는 지금 이름을 글자로 적어 놓고 본다. 이름을 바꾸면 `impl_dirs`와 그 시험을 같은 PR에서 고친다.

## 25. 세션 빈 HOME과 bun 캐시 (session empty HOME and bun cache)

세션 워크플로 여섯 개는 `빈 HOME` 단계에서 HOME을 바꾸기 전에 자체 실행기의 bun 캐시 폴더를 정한다.

| 자리 | 파일 |
| --- | --- |
| `빈 HOME` 단계 | `.github/workflows/`의 `wf-design.yml`, `wf-followups.yml`, `wf-implement.yml`, `wf-reflect.yml`, `wf-review.yml`, `wf-summary.yml` |
| 막는 시험 | `scripts/test_wf_shell_steps.py`의 `BunCacheStepTest` |

- **묶인 이유**: 같은 단계를 여섯 파일이 각자 적는다.
- **끊기면**: 한 파일만 빠지면 그 워크플로만 매번 부품을 새로 받아 `Fail extracting tarball`이 다시 난다. 오류 없이 느려지기만 한다.
- **막는 것**: 여섯 파일의 `run`과 `env`가 글자까지 같은지, 자체 실행기와 호스트에서 `GITHUB_ENV`에 적히는 줄, 30일 비우기를 `BunCacheStepTest`가 본다. 단계를 고치면 여섯 파일을 같이 고친다.

## 묶음을 줄이는 법

적어 두는 것은 임시방편이다. 줄이는 수단은 넷이고, 위로 갈수록 좋다.

1. **없앤다.** 한쪽이 다른 쪽 결과를 그대로 받게 만든다. 웹이 서버가 계산한 정렬값을
   그대로 쓰면 확실성 묶음(1번)이 사라진다.
2. **한 곳에 모은다.** 같은 규칙이 두 함수에 적혀 있으면 하나로 뽑는다. 즉시 알림 창을
   서버 한 곳으로 되돌린 것이 이것이다.
3. **같이 읽는 계약 파일을 둔다.** 없앨 수 없으면 양쪽이 같은 파일을 읽게 한다.
   `api/src/test/resources/contracts/certainty-cases.json`을 Java 테스트와 JS 테스트가 함께 읽는다.
4. **맞대는 검사를 둔다.** 계약 파일도 못 만들면 양쪽 목록을 맞대는 스크립트를 둔다.
   `verify-analytics-event-contract.mjs`가 그것이다. 빠진 쪽도 남는 쪽도 잡는다.

넷 다 안 되면 이 표에 적는다. 적는 것은 다섯째가 아니라 실패의 기록이다.

## 이 문서를 고칠 때

- 묶음을 하나 줄였으면 그 줄을 지운다. 줄어든 것이 이 문서의 성과다.
- 새 사고가 나면 "이 저장소에서 실제로 난 일"에 한 건 더한다. 네 칸을 다 적는다:
  묶음, 왜 테스트가 못 잡았나, 해결, 그리고 무엇이 화면에 보였나.
- "끊기면 무엇이 보이나"를 빼고 적지 않는다. 그 칸이 없으면 다음 사람이 이 표를
  읽고도 절반만 고친다.
