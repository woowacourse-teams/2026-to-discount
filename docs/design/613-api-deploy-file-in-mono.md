# 613. API 배포 파일의 정본을 mono로 옮기고 없앤 선택지 안내를 고친다

이슈: [#613](https://github.com/woowacourse-teams/2026-to-discount/issues/613)

## 요약

`nn98/delivery-discount-api`의 `.github/workflows/deploy.yml`을 mono `api/.github/workflows/deploy.yml`로 옮겨 정본으로 삼는다. 미러가 `api/.github/`도 복사한다. 배포 저장소에는 사람이 커밋하지 않는다. 되돌린 수동 선택지 "할인 브랜드가 줄어도 배포"를 가리키는 안내 두 곳은 `--accept-fewer-brands` 직접 실행으로 고친다.

## 지금 상태 (2026-12-31 mono main `59de2961`에서 확인)

- `.github/workflows/mirror-deploy-repos.yml` 103~106행: `rsync -a --delete --exclude '.git/' --exclude '.github/'`. web, api 둘 다 같은 줄을 쓴다. 머리 주석 19~22행이 `.github`를 지키는 까닭(deploy.yml)을 적는다.
- `api/deploy/prod/README.md` 39행: "수동 실행에서 "할인 브랜드가 줄어도 배포"를 켠다".
- `api/deploy/prod/stage_deploy.py` 281행: `log('의도한 변화면 수동 실행에서 "할인 브랜드가 줄어도 배포"를 켜고 다시 실행한다')`.
- `api/deploy/prod/test_stage_deploy.py` 289행: 위 문구를 글자 그대로 본다.
- 규칙이 서로 다르다: `docs/CHANGE-PROPAGATION.md` 184행은 "미러에 직접 커밋한다", `docs/WORKFLOW.md` 14행과 `docs/DEV-ENVIRONMENT.md` 20행은 사람이 push하지 않는다, `docs/CAPABILITIES.md` 143행은 "이 저장소에는 배포 워크플로가 없다(ADR-002)".
- 이 세션은 배포 저장소를 읽을 수 없어 `deploy.yml` 본문은 보지 못했다(미관측). 공개 불가 값 검사는 구현자가 본문을 받은 뒤 한다(아래 2).

## 번지는 범위

`docs/CHANGE-PROPAGATION.md` 8절 "배포 알림" 묶음(`deploy_message.py` ↔ `stage_deploy.py` 종료 코드 ↔ 미러 `deploy.yml`)에 걸린다. 이번에 `deploy.yml`이 mono에 들어오므로 묶음 셋이 한 저장소에 모인다. 같은 줄의 "직접 커밋한다, 순서는 mono 병합 → 미러 반영 확인 → deploy.yml 커밋"을 "한 커밋에서 같이 고친다"로 바꾼다. 종료 코드와 `deploy.yml`을 맞대는 새 시험은 이번에 넣지 않는다(파일만 옮기는 변경이라 동작이 그대로다). 후속 후보로 적는다.

`web/`은 같은 rsync 줄을 쓰지만 이슈가 동작을 바꾸지 말라고 한다. 묶음 밖이다.

## 할 일

### 1. 배포 파일 옮기기

- 구현자가 `gh api repos/nn98/delivery-discount-api/contents/.github/workflows/deploy.yml?ref=main`(또는 공개 저장소 clone)으로 받은 본문을 바이트 그대로 `api/.github/workflows/deploy.yml`에 둔다. 받은 커밋 SHA를 PR 본문에 적는다.
- 배포 저장소 `.github/` 아래 파일 목록 전체를 같이 적는다. `deploy.yml` 하나가 아니면 3의 실패 조건에 걸리므로 병합 전에 사람에게 묻는다.
- mono에서는 최상위 `.github/workflows/`만 Actions가 읽으므로 `api/.github/`는 여기서 돌지 않는다. 확인: 병합 전 PR의 Checks 목록에 `deploy.yml`의 이름이 없다.

### 2. 공개 불가 값 검사 (사람 확인 필요)

배포 저장소도 공개지만(`docs/ARCHITECTURE.md` 16행) mono는 팀 저장소라 노출이 넓다. 본문에서 다음을 찾는다.

| 찾는 것 | 예 | 있으면 |
| --- | --- | --- |
| 서버 내부 경로 | 홈 아래 절대 경로, systemd 유닛 경로 | `vars.DEPLOY_DIR` 같은 저장소 변수로 뺀다 |
| 주소, 포트 | IP, 호스트 이름 | 저장소 변수 |
| 비밀 값 그 자체 | 토큰 문자열 | 시크릿. 발견하면 즉시 멈추고 교체를 사람에게 요청 |
| 시크릿 이름 | `secrets.SLACK_OPS_TOKEN` | 이름만은 공개 가능으로 본다(mono 미러 워크플로가 이미 같은 이름을 쓴다). 새 이름이면 목록으로 묻는다 |

- 저장소 변수는 배포 저장소(`nn98/delivery-discount-api`)에 만들어야 한다. 워크플로가 거기서 돌기 때문이다. 이 설계는 값을 바꾸지 않고, 찾은 목록과 뺄 안을 PR 본문에 적어 사람 승인 뒤에만 뺀다. 변수로 빼면 "글자 그대로 같다"는 끝 조건이 "mono 사본과 미러 사본이 같다"로 바뀐다(미러가 mono 것을 덮으므로 여전히 성립).
- 다른 문서처럼 `<서버>` 꼴 자리표시로 바꾸는 것은 하지 않는다. 실행 파일이라 값이 깨진다.

### 3. 미러가 `api/.github/`를 복사

api 쪽만 rsync 대상에 `.github/`를 넣는다. web은 지금처럼 `.github/`를 제외하고 지킨다.

- matrix에 `keep_github: true|false`(api true, web false)를 둔다. false면 지금 줄 그대로, true면 `--exclude '.github/'`를 빼고 돌린다. `--delete`는 그대로라 mono에서 지운 배포 파일은 미러에서도 사라진다.
- 덮기 전에 지킴 검사: `keep_github`일 때, `/tmp/target/.github` 아래 파일 중 `api/.github` 아래에 없는 것이 있으면 `::error::`로 목록을 찍고 `exit 1`. 지우지 않는다. 비교는 `comm -23 <(cd /tmp/target && find .github -type f | sort) <(cd api && find .github -type f | sort)` 꼴. 내용만 다른 `deploy.yml`은 덮는다(mono가 정본).
- 검사는 rsync보다 앞, 받기 확인(96~99행) 뒤에 둔다. 실패하면 기존 슬랙 알림 단계가 돈다.
- 머리 주석 19~22행을 "`.github`: web은 미러 쪽 것을 지킨다, api는 mono `api/.github/`가 정본"으로 고친다.

양성 신호: 검사 단계가 "지킬 파일 0개, 비교 N개"를 찍게 해 검사가 돌았음을 로그로 보인다.

### 4. 배포 키로 워크플로 파일을 push할 수 있는가

GitHub는 `.github/workflows/` 아래를 바꾸는 push에 OAuth/PAT라면 `workflow` 범위를 요구한다. SSH deploy key는 쓰기 권한(`read_only: false`)이면 이 범위 검사가 없다. 확인 방법:

1. 사람이(쓰기 권한자) `gh api repos/nn98/delivery-discount-api/keys`로 `MIRROR_KEY_API`에 해당하는 키의 `read_only`가 `false`인지 본다.
2. 첫 병합의 미러 실행 로그에서 `git push origin HEAD:main`이 성공하고, 배포 저장소의 새 커밋 diff에 `.github/workflows/deploy.yml`이 들어 있거나 "바뀐 것이 없다"(바이트 같음)가 찍히는지 본다. 첫 병합은 내용이 같아 diff가 없을 수 있다. 이 경우 실제 push 가능 여부는 다음 배포 파일 변경에서야 증명된다. 그래서 같은 PR에 `deploy.yml` 주석 한 줄(정본 위치 안내: "정본은 mono api/.github/workflows/deploy.yml. 여기서 고치지 않는다")을 더해 첫 병합에서 실제로 워크플로 파일 push가 일어나게 한다. 주석이므로 동작은 같다.
3. push가 `refusing to allow ... workflow` 등으로 거부되면 키 권한이나 PAT 범위를 넓히지 않는다. 미러 실패가 슬랙으로 오고, 구현/반영 세션은 멈춰서 이슈에 묻는다. 이때 미러 커밋 전체가 거부되므로 api 배포가 멈춘다. 복구는 mono에서 이 PR을 revert한다.

### 5. 없앤 선택지 안내 고치기

- `api/deploy/prod/README.md` 39행: "그때는 `--accept-fewer-brands`를 붙여 `stage_deploy.py`를 직접 실행한다."
- `api/deploy/prod/stage_deploy.py` 281행: `log("의도한 변화면 --accept-fewer-brands를 붙여 stage_deploy.py를 직접 실행한다")`.
- `api/deploy/prod/test_stage_deploy.py` 289행의 `hint`를 같은 문구로. 구조로도 박는다: 로그에 `수동 실행`이 없음을 `assertNotIn`으로 본다(되돌린 선택지 이름이 돌아오지 않게).
- 확인: `grep -rn "줄어도 배포" api docs --exclude-dir=design --exclude-dir=archive`가 0건. 0건이 grep 실패가 아님을 보이려고 같은 명령으로 `accept-fewer-brands`가 1건 이상 나오는 것을 같이 본다.

### 6. 문서 규칙 맞추기

한 문장으로 맞춘다: "배포 저장소에는 사람이 커밋하지 않는다. 배포 파일도 mono(`api/.github/workflows/deploy.yml`)에서 고친다."

- `docs/CHANGE-PROPAGATION.md` 184행(위 "번지는 범위").
- `docs/WORKFLOW.md` 14행 표와 7절에 배포 파일 위치를 더한다.
- `docs/DEV-ENVIRONMENT.md` 20행: "모노레포 쪽에는 배포 워크플로가 없다"를 "배포 워크플로 정본은 `api/.github/`에 있고 mono에서는 돌지 않는다"로.
- `docs/CAPABILITIES.md` 143행 같은 취지로.
- `docs/design/`, `docs/archive/`, `docs/incidents/`, ADR 본문은 지난 기록이라 그대로 둔다.
- 새 파일이 생기므로 `python scripts/generate_project_structure.py`로 `docs/PROJECT-STRUCTURE.md`를 다시 만든다(9절).

## 시험

- `python -m unittest api/deploy/prod/test_stage_deploy.py` 초록(문구, `assertNotIn`).
- 미러 지킴 검사는 워크플로 셸이라 단위 시험이 없다. PR 본문에 로컬 재현을 적는다: 빈 디렉터리 둘로 `.github/extra.yml`이 있는 경우 실패, 없는 경우 통과.
- 병합 전 시험에 `수집 시각을 피해 사람이 병합`을 적는다. 병합하면 미러를 거쳐 운영 API가 다시 배포된다. 자동 병합하지 않는다.
- 병합 뒤: 미러 실행 성공, 배포 저장소 `deploy.yml`과 mono 파일의 `git hash-object`가 같음, 이어서 배포 저장소 Build and Deploy가 한 번 돌아 헬스체크 성공.

## 사람에게 묻는 것

1. 정함(사용자 2026-12-31): 2의 검사에서 나온 배포 폴더 경로는 저장소 변수로 뺀다. `deploy.yml`의 `DEPLOY_DIR`은 `${{ vars.DEPLOY_DIR }}`로 받고, 값이 비면 빌드 전에 까닭을 적고 실패한다. 변수는 배포 저장소에 이미 만들어 두었다. 실제 경로는 설계 문서, PR 본문, 주석에 적지 않는다.
2. 정함(사용자 2026-12-31): 4-1의 deploy key는 쓰기가 가능하다(`read_only: false`).
3. 배포 저장소 `.github/` 아래에 `deploy.yml` 말고 다른 파일이 있으면 mono로 같이 옮길지.

## 하지 않는 것

- web 미러 동작 변경.
- deploy key나 PAT 권한 확대.
- `deploy.yml`의 배포 단계 동작 변경(정본 안내 주석 한 줄과, 사람에게 묻는 것 1로 정한 `DEPLOY_DIR` 변수화와 빈 값 검사만).
