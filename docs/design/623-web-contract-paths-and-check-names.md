# 623. API만 바꾼 PR에도 웹 계약 시험을 돌리고, 웹과 API 검사를 이름으로 구분한다

이슈: [#623](https://github.com/woowacourse-teams/2026-to-discount/issues/623)

## 요약

- `check-web.yml`의 PR, main push 경로에 웹 시험이 읽는 `api/` 파일을 더한다. 목록이 시험과 어긋나면 깨지는 파이썬 시험을 둔다.
- 작업 id를 `check`에서 `check-web`, `check-api`로 바꾼다. 구조 검사(`check-project-structure.yml`)의 `check`는 그대로 둔다.
- `wf-approve.yml`은 PR이 바꾼 파일을 보고 `api/**`이면 `check-api`, `web/**`이면 `check-web`의 성공을 요구한다. 없으면 병합하지 않고, 이름을 바꾸기 전 브랜치일 수 있으니 `main`을 합치라고 안내한다.

## 지금 상태 (2027-01-01 mono main `20dd2851`에서 확인)

- `.github/workflows/check-web.yml` 8, 11행: 경로가 `web/**`, 자기 파일뿐. 17행 작업 id `check`, `name:` 없음 → check run 이름 `check`.
- `.github/workflows/check-api.yml` 18행, `check-project-structure.yml` 20행: 둘 다 작업 id `check`.
- `wf-approve.yml` 41~57행 `VERDICT_JQ`: 이름과 상관없이 실패, 대기, 성공만 센다. 어떤 검사가 돌아야 하는지는 모른다. `scripts/test_wf_approve_verdict.py`가 이 블록을 꺼내 시험한다.
- `result-comment.yml` 9행은 워크플로 이름(`Check API`, `Check Web`)을 본다. 작업 id를 바꿔도 그대로 맞는다.
- 웹 시험이 읽는 `web/` 밖 파일(grep `apiFile(`, `../../api/`로 찾음, 전부 `api/` 아래):

| 파일 | 읽는 자리 |
| --- | --- |
| `api/src/main/java/com/discounttracker/analytics/EventController.java` | `web/scripts/verify-analytics-event-contract.mjs` 47행 |
| `api/src/main/java/com/discounttracker/analytics/ReportLedger.java` | `web/src/report.test.js` 6행 |
| `api/src/main/java/com/discounttracker/analytics/ReportController.java` | `web/src/report.test.js` 10행 |
| `api/src/test/resources/contracts/certainty-cases.json` | `web/src/filters.test.js` 118행 |
| `api/src/test/resources/contracts/banner-cases.json` | `web/src/bannerContract.test.js` 15행 |
| `api/src/test/resources/contracts/offer-cases.json` | `web/src/offerContract.test.js` 13행 |
| `api/src/test/resources/contracts/platforms.json` | `web/src/platformsContract.test.js` 10행 |
| `api/src/main/resources/brands.yml` | `web/src/filters.test.js` 556행 |
| `api/src/main/resources/data/export.json` | `web/src/offerSharing.test.js` 148행 |

이슈 본문에 없던 것: `export.json`, 계약 JSON 넷.

## 번지는 범위

- `docs/CHANGE-PROPAGATION.md` 7절(행동 이벤트)과 1절(확실성)의 "막는 것"은 웹 검사가 돌아야 성립한다. 이번 변경이 그 전제를 API 쪽 PR에도 세운다. 표 자체는 그대로다.
- 15절 묶음(`wf-review.yml` 꼴 ↔ `wf-approve.yml` 보류)은 건드리지 않는다. 검사 판정 단계만 바꾼다.
- 새 묶음이 생긴다: 작업 id `check-web`, `check-api` ↔ `wf-approve.yml`의 요구 이름. 구현자가 CHANGE-PROPAGATION에 22절로 적는다(자리 둘, 끊기면 "모든 `/approve`가 '검사 없음'으로 멈춘다", 막는 것은 아래 시험 2).
- `wf-approve.yml`은 tracker도 부른다. tracker에는 `api/`, `web/`이 없어 요구가 생기지 않는다. 그대로 동작해야 하므로 시험에 "바뀐 파일이 둘 다 아니면 요구 없음"을 넣는다.
- 브랜치 보호 필수 검사가 `check`를 이름으로 걸고 있는지 이 세션은 보지 못했다(미관측). 사람에게 묻는 것 1.

## 할 일

### 1. `check-web.yml` 경로

PR과 push 두 `paths`에 같은 목록을 둔다.

```
'web/**', '.github/workflows/check-web.yml',
'api/src/main/java/com/discounttracker/analytics/EventController.java',
'api/src/main/java/com/discounttracker/analytics/ReportController.java',
'api/src/main/java/com/discounttracker/analytics/ReportLedger.java',
'api/src/test/resources/contracts/**',
'api/src/main/resources/brands.yml',
'api/src/main/resources/data/export.json'
```

- 계약 폴더는 `**`로 묶는다. 새 계약 JSON을 웹이 읽기 시작해도 경로를 안 고쳐도 된다.
- 위에 한 줄 주석: "웹 시험이 읽는 api 파일. `scripts/test_check_web_paths.py`가 맞댄다(#623)".

### 2. 목록 맞대는 시험 `scripts/test_check_web_paths.py`

- 웹 시험이 읽는 자리를 구조로 모은다: `web/src/**/*.js`, `web/scripts/*.mjs`에서
  - `apiFile('a', 'b', ...)` 호출의 문자열 인자를 `/`로 이어 `api/` 앞에 붙인다.
  - `new URL('../../api/...', import.meta.url)`은 파일 위치 기준으로 풀어 저장소 상대 경로로 바꾼다.
- `check-web.yml`을 yaml로 읽어 `on.pull_request.paths`와 `on.push.paths`를 얻는다. 두 목록이 같아야 한다.
- 모은 경로마다 `fnmatch`(GitHub 글롭: `**`는 `/` 포함)로 어느 한 패턴에 맞아야 한다. 맞지 않는 경로를 실패 메시지에 모두 찍는다.
- 양성 신호: 모은 경로 수가 9 이상(지금 표)이어야 한다. 0건이면 정규식이 깨진 것이므로 실패. 모은 파일마다 실제로 존재해야 한다(`apiFile` 인자를 잘못 풀면 여기서 걸린다).
- 반대 방향: `api/` 아래의 패턴 중 어느 모은 경로에도 안 맞는 것이 있으면 실패(남는 쪽도 잡는다. 계약 폴더 `**`는 그 폴더 파일 하나 이상에 맞으면 통과).
- `python -m unittest scripts/test_check_web_paths.py`로 돈다. 같은 폴더 다른 시험을 부르는 자리(구조 검사 워크플로 등)가 있으면 거기에 넣는다. 없으면 `check-project-structure.yml`에 단계 하나로 더한다(구조 검사는 늘 돈다).

### 3. 작업 이름

- `check-web.yml` 17행 `check:` → `check-web:`. `check-api.yml` 18행 `check:` → `check-api:`. `name:`은 달지 않는다(check run 이름 = 작업 id).
- `check-project-structure.yml`은 고치지 않는다.
- `docs/WORKFLOW.md` 209행 표에 작업 이름을 괄호로 더한다.

### 4. `wf-approve.yml` 필수 검사

판정식 `VERDICT_JQ`에 인자 `$required`(이름 배열)를 더한다. 출력에 `missing`을 더한다.

- 기존 판정 뒤, verdict가 `failure`가 아니고 `pending`도 아니면: `$required` 중 `$okn`에 없는 이름을 `missing`에 모은다. 비지 않으면 `verdict: "missing"`.
- `$required`가 비면 지금과 똑같다(tracker, 문서만 바꾼 PR).
- 셸: `sha`를 얻은 뒤 `gh api --paginate "repos/$REPO/pulls/$pr/files?per_page=100" --jq '.[].filename' > "$RUNNER_TEMP/files.txt"`. 실패는 set -e로 단계 실패(미관측을 '요구 없음'으로 내지 않는다). 파일이 0줄이면 `exit 1`(PR에 바뀐 파일이 없을 수 없다).
- `required=$(jq -Rn '[inputs] | [ (if any(startswith("api/")) then "check-api" else empty end), (if any(startswith("web/")) then "check-web" else empty end) ]' "$RUNNER_TEMP/files.txt")`. 판정식에 `--argjson required "$required"`.
- `case`에 `missing)` 가지: 댓글 "필요한 검사가 없거나 성공하지 않았다: <이름>. 방금 push했으면 검사가 끝난 뒤 다시 단다. 기다려도 검사가 안 뜨고 검사 이름을 `check-api`, `check-web`으로 바꾸기 전(#623)에 만든 브랜치라면 `main`을 합쳐 검사를 다시 돌린 뒤 `/approve` 를 다시 단다." 후 `exit 0`.
- `check-api`가 `skipped`이면 `$okn`에 없으므로 `missing`이다. 의도한 동작이다.
- 판정식 안의 `$run` 제외(자기 실행 빼기)는 그대로다.

## 시험

1. `scripts/test_check_web_paths.py` (위 2). 확인: `EventController.java`를 가리키는 패턴을 지우면 빨개지는 것을 로컬에서 한 번 보고 PR 본문에 적는다.
2. `scripts/test_wf_approve_verdict.py`에 더한다(판정식을 꺼내 도는 기존 틀):
   - `required=["check-api"]`, `check-api` 성공 → success.
   - `required=["check-api"]`, 검사가 `check`(옛 이름)만 성공 → missing, `missing=["check-api"]`.
   - `required=["check-api","check-web"]`, `check-web`만 성공 → missing `["check-api"]`.
   - `required=["check-api"]`, `check-api` 실패 → failure(missing보다 실패가 먼저).
   - `required=["check-api"]`, `check-api` 진행 중 → pending.
   - `required=[]` → 기존 사례 전부 그대로(tracker 회귀).
3. 필수 이름 계산(`jq -R` 한 줄)도 워크플로에서 꺼내 시험한다: `api/x`만 → `["check-api"]`, `web/x`, `api/y` → 둘, `docs/x` → `[]`. `scripts/test_wf_shell_steps.py`의 꺼내기 방식을 따른다.
4. 병합 뒤 확인(끝 조건): `EventController.java`만 바꾼 PR(주석 한 줄이라도)의 Checks에 `check-web`, `check-api`, `check`가 같이 뜬다. 구현 PR 자체가 `.github/workflows/`를 바꾸므로 구현 PR에서도 세 이름을 확인할 수 있다.

## 사람에게 묻는 것

1. main 브랜치 보호의 필수 검사에 `check`가 이름으로 걸려 있는가. 걸려 있으면 구조 검사의 `check`가 계속 채우므로 막히지 않는다. `check-web`, `check-api`를 필수 검사로 더할지는 사람 결정(경로 필터로 안 도는 PR이 영영 대기하므로 더하지 않기를 권한다. 판정은 `/approve`가 한다).
2. 다른 저장소(tracker)의 병합 판정이 mono의 `check`를 본다는 이슈 문장의 출처. 이 설계는 구조 검사 이름을 안 바꾸므로 영향이 없다고 본다.

## 하지 않는 것

- 구조 검사 작업 이름 변경.
- `check-api.yml` 경로 변경(api 시험은 `web/`을 읽지 않는다. 같은 grep을 `api/`에 돌려 `../web`이 0건, 양성 신호로 `../` 포함 읽기가 있는지 구현자가 확인해 PR에 적는다).
- 브랜치 보호 설정 변경.
