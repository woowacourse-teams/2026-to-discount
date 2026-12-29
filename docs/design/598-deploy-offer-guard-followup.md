# 598. 할인 수 비교 배포 가드 후속

이슈: https://github.com/woowacourse-teams/2026-to-discount/issues/598
앞 작업: #587(배포 전후 할인 브랜드 수 비교), 겹치는 #590(닫기 전)

## 한 줄

`api/deploy/prod/stage_deploy.py`의 할인 수 비교가 막은 배포를 풀 길을 수동 실행에 주고, 막힌 사유를 따로 알리고, 재는 쪽의 구멍(한 번 실패, 0개, 덜 읽은 파일)을 막는다.

## 변경 전파

`docs/CHANGE-PROPAGATION.md` 8번 "배포 알림" 묶음에 든다: 문구 `deploy_message.py` ↔ 종료 코드 `stage_deploy.py` ↔ 미러 `deploy.yml`.

- 이번 작업에 셋 다 넣는다. 새 종료 코드를 더하므로 하나라도 빠지면 알림이 "기존 실패 문구"로 떨어지거나 미러 단계가 코드를 모른다.
- 미러 `deploy.yml`은 `.github/`라 mono 시험이 닿지 않는다. 순서는 문서대로 mono 병합 → 미러 반영 확인 → 미러 `deploy.yml` 커밋. 이 커밋은 구현자가 PR 본문에 바꿀 내용을 적고 사람이 한다(세션은 미러에 쓰지 않는다).
- 19번(배포 로그 문구)은 tracker의 `deploy_export.py` 문구라 이 스크립트와 무관하다. 안 건드린다.

## 지금 모습(관측)

- `Ops.measure`는 5번 중 하나라도 예외면 `Measurement(None, None)`이다(`stage_deploy.py:113-122`).
- `fetch_brand_count`는 `/api/brands` 목록 길이를 센다. `BrandComparison.offers`가 빈 브랜드도 센다.
- 막히면 `STAGE_FAILED`(1)로 끝나 알림이 "임시 인스턴스가 구동 실패했습니다"로 나간다.
- `--accept-fewer-brands`면 `serves_enough_brands`가 `candidate.brand_count is None`이어도 참을 돌려준다. 응답 없는 새 버전이 통과한다.
- 막은 뒤 `stop_stage` 결과를 버리고 1로 끝난다.
- 배포 뒤 측정은 찍기만 한다. 0개나 응답 없음도 0으로 끝난다.
- 준비 확인 `healthy`는 200과 목록만 본다. 오퍼는 `OfferStartupLoader`(ApplicationRunner)가 읽는데, 웹 서버는 러너보다 먼저 포트를 연다. 그 틈에 `[]`이 200으로 나가면 새 버전이 0개로 재여 막힌다.
- 미러 `deploy.yml`은 `--accept-fewer-brands`를 넘길 입력이 없다. 로그가 권하는 선택지를 줄 길이 없다.

## 바꿀 것

### 1. 세는 기준: 할인이 있는 브랜드 (#590에서 옮김)

`fetch_brand_count`는 `offers`가 비지 않은 항목만 센다. 항목이 목록이 아니거나 `offers`가 없으면 예외로 본다(못 셌다 = 측정 실패). 구조로 짚는다: 칸 이름 `offers`는 `BrandComparison` 레코드 칸이다.

### 2. 측정: 성공한 값만 쓴다

`measure`는 실패한 회차를 건너뛰고 성공한 값으로 낸다. 브랜드 수는 성공 값의 최댓값이 아니라 마지막 성공 값, 시간은 성공 회차의 중앙값. 성공이 0회일 때만 응답 없음. `Measurement`에 `samples_ok`(성공 회차 수)를 더해 로그에 `브랜드 N개, 응답 Mms(5회 중 4회)`로 찍는다.

### 3. 덜 읽은 상태를 재지 않는다

임시 인스턴스 준비 확인을 "오퍼 파일을 다 읽었다"의 양성 신호로 바꾼다. 안은 둘이다.

- **고른 안**: 관리 포트(같은 서버 안, `DISCOUNT_METRICS_PORT`)에 readiness 프로브(`/actuator/health/readiness`)를 연다. Spring Boot는 ApplicationRunner가 끝난 뒤에야 `ACCEPTING_TRAFFIC`로 바꾸므로, UP이면 `OfferStartupLoader`가 끝났다는 뜻이다. `application.yml`의 `management.endpoint.health.probes.enabled: true`와 `health` 노출만 더한다. 외부 포트에는 안 연다.
  - `stage_deploy`의 `wait_healthy`는 readiness UP과 `/api/brands` 200을 둘 다 본다. `Config`에 `stage_metrics_port`, `primary_metrics_port`를 둔다(기본값은 서버 환경 파일과 맞춘다. 값은 구현자가 beggars-ops 환경 파일 이름으로 확인하고 PR에 적는다. 모르면 인자로 받는다).
- 버린 안: `/api/brands`가 0이면 몇 초 더 다시 잰다. 파일이 정말 비었을 때와 덜 읽었을 때를 구분하지 못한다(먼저 알 것 1).

OfferRepository가 파일이 없어 빈 목록으로 뜬 경우도 러너는 끝나므로 UP이다. 이때 새 버전 0개는 기준 미달로 막힌다. 의도한 일이다.

### 4. 판정과 종료 코드

새 종료 코드 `OFFERS_DROPPED = 4`: 임시 인스턴스는 떴는데 할인 브랜드가 기준보다 적어 막았다. 본 인스턴스는 그대로.

`serves_enough_brands`를 고친다.

| 새 버전 측정 | 기준 이상 | 기준 미만 |
| --- | --- | --- |
| 응답 있음, 1개 이상 | 통과 | 막음(4). `--accept-fewer-brands`면 통과 |
| 응답 있음, 0개 | — | 막음(4). `--accept-fewer-brands`여도 막음 |
| 응답 없음 | — | 막음(1, 구동 실패와 같은 부류). 옵션과 무관 |

- 기준: 배포 전 값이 있으면 `round(전 × 0.8)`, 없으면 1(지금과 같음). 배포 전이 0이면 기준 1.
- 막은 뒤 `stop_stage`가 실패하면 3(NEEDS_HUMAN).
- `--accept-fewer-brands`로 통과하면 로그에 `기준 미달이지만 --accept-fewer-brands로 배포한다`를 남긴다.

### 5. 배포 뒤 측정

임시 인스턴스를 내린 뒤 본 인스턴스를 재고, 응답 없음이거나 0개면 3(NEEDS_HUMAN)으로 끝낸다. 되돌리지는 않는다(이미 새 jar가 섰고 임시 인스턴스도 내려 받을 곳이 없다. 사람이 본다). jar 정리(`prune`)는 그대로 한다. 세 값 로그는 한 줄로 모은다: `할인 브랜드 배포 전 N / 새 버전 N / 배포 뒤 N`.

### 6. 알림 문구

`deploy_message.MESSAGES`에 4를 더한다. **문구는 세션이 정하지 않는다**(CHANGE-PROPAGATION 6번, README). 구현자는 아래 안을 PR에 올리고 사용자 확인을 받은 뒤 넣는다. 확인 전에는 4를 넣지 않고 PR을 초안으로 둔다.

- 안: `할인 브랜드 수가 줄어 배포를 멈췄습니다. 본 서버는 그대로입니다`

`test_deploy_message.py`의 키 집합 대조에 4가 들어간다.

### 7. 수동 실행 입력(미러 `deploy.yml`)

`workflow_dispatch`에 불리언 입력 `accept_fewer_brands`(기본 false, 설명 "할인 브랜드가 줄어도 배포")를 더하고, 참이면 `stage_deploy.py`에 `--accept-fewer-brands`를 넘긴다. push로 돈 배포는 늘 false. 종료 코드 처리에서 4를 실패로 보되 `deploy_message.py`로 문구를 받게 한다. 4를 막은 로그 끝 줄은 `수동 실행에서 "할인 브랜드가 줄어도 배포"를 켜고 다시 실행한다`로 바꾼다.

## 복구 배포와 급한 되돌리기

- 본 인스턴스가 멈춘 채 배포: 배포 전 측정이 응답 없음 → 기준 1. 새 버전이 1개 이상이면 통과. 막히지 않는다. 시험으로 박는다.
- 급한 되돌리기(옛 jar로 다시 실행): 옛 jar가 덜 세면 4로 막힌다. 수동 실행에서 입력을 켜면 통과. 옛 jar가 응답이 없으면 막는 것이 맞다. README "되돌리는 기준"에 이 한 줄을 더한다.
- 옛 jar에 readiness 프로브가 없을 수 있다(이번 변경 전 jar). 프로브가 404면 `/api/brands`만 보는 지금 방식으로 떨어지고 로그에 `readiness 없음, 목록 응답으로 판정`을 남긴다. 404 아닌 실패(연결 거부 등)는 아직 아님으로 본다.

## 시험(`api/deploy/prod/test_stage_deploy.py`, `test_deploy_message.py`)

항목마다 하나 이상.

1. 할인이 없는 브랜드는 세지 않는다. `offers` 칸이 없으면 측정 실패.
2. 5회 중 1회 실패해도 성공 값으로 비교한다. 5회 모두 실패면 응답 없음.
3. readiness가 UP 되기 전 `/api/brands`가 `[]`여도 재지 않는다(측정 호출이 UP 뒤에만 일어난다). readiness 404면 목록 응답으로 판정.
4. 기준 미달 → 4, 본 인스턴스 재시작 없음. `--accept-fewer-brands`면 진행.
5. `--accept-fewer-brands`여도 새 버전 응답 없음 → 1, 0개 → 4.
6. 막은 뒤 임시 인스턴스를 못 내리면 3.
7. 배포 뒤 0개, 응답 없음 → 3. 정상이면 0과 세 값 한 줄.
8. 본 인스턴스가 멈춘 상태의 배포는 막히지 않는다.
9. `deploy_message` 키 집합 {0,1,2,3,4}, `main --accept-fewer-brands` 인자 전달.

자바 쪽: readiness 노출을 `management` 설정 시험 하나(관리 포트에서 `/actuator/health/readiness` 200, 외부 포트에서 404)로 박는다.

## 끝 조건

- 위 시험이 초록.
- 운영 배포 한 번에서 세 값 한 줄이 로그에 찍힌다(사람이 확인해 이슈에 남긴다).
- 미러 `deploy.yml` 입력 반영 확인.
- #590은 1번(할인 있는 브랜드만)과 "못 세면 막기"(표의 응답 없음 줄)를 옮긴 뒤 닫는다.

## 건드리는 파일

- `api/deploy/prod/stage_deploy.py`, `test_stage_deploy.py`, `deploy_message.py`, `test_deploy_message.py`, `README.md`
- `api/src/main/resources/application.yml`(관리 포트 health, probes), 시험 하나
- 미러 `deploy.yml`(사람)

## 하지 않는 것

- 0.8 기준값 조정. 측정으로 정한 값이 아니라는 사실은 그대로 둔다.
- 응답 시간 자동 판정.

## 변경 이력

- 2026-12-28: 이슈 댓글에 설계를 바꾸는 내용은 없었다(`/approve-design`만). 구현 중 정한 두 가지를 적는다.
  - 임시 인스턴스 관리 포트 값은 beggars-ops 환경 파일을 볼 수 없어 확인하지 못했다. `--stage-metrics-port`(또는 `STAGE_METRICS_PORT`)를 안 주면 임시 인스턴스는 readiness 없이 목록 응답만 본다. 본 인스턴스는 기본 9090.
  - 사용자 확인 전이라 `deploy_message.MESSAGES`에 4를 넣지 않았다. 확인되면 4를 더하고 `test_deploy_message.py` 키 집합 대조에서 `| {sd.OFFERS_DROPPED}` 보정을 뺀다.
- 2026-12-29: 6절 문구 안을 사용자가 확정해 4를 넣었다. 다시 실행하라는 안내는 옵션으로 풀리는 경우(1개 이상, 기준 미만)에만 남긴다.
