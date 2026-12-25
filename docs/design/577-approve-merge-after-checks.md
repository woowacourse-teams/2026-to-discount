# 577. /approve는 검사가 끝나고 성공한 PR만 병합한다

이슈: [#577](https://github.com/woowacourse-teams/2026-to-discount/issues/577)

## 문제

`.github/workflows/wf-approve.yml`(PR 댓글 `/approve`로 병합하는 정본 워크플로, mono와 tracker가 같이 부름)은 첫 줄과 권한만 보고 `gh pr merge --squash --delete-branch`를 부른다. 브랜치 보호가 없는 저장소에서는 검사가 도는 중이거나 실패한 PR도 병합된다.

## 변경 묶음

`docs/CHANGE-PROPAGATION.md`에 `wf-approve.yml` 묶음은 없다. 호출하는 쪽(mono와 tracker의 `/approve` 호출 워크플로)은 `uses:`로 정본을 부르기만 하므로 함께 고칠 자리가 없다. 입력(`runner`)과 비밀값은 바꾸지 않는다.

## 결정

1. **판정은 `jq` 식 하나, 워크플로 안에 둔다.** 재사용 워크플로는 호출 저장소(tracker)에서 돌아 mono의 `scripts/`를 읽을 수 없다(체크아웃 단계가 없음). 그래서 식을 `wf-approve.yml`의 한 단계 `env.VERDICT_JQ`에 문자열로 두고, 시험은 그 문자열을 YAML에서 꺼내 고정 입력에 돌린다.
2. **입력은 head 커밋의 check run(검사 실행)과 commit status(상태) 둘 다.** 외부 검사(Vercel 프리뷰 등)는 status로 온다.
   - `pr=$(…)` 다음에 `sha=$(gh pr view "$pr" --json headRefOid -q .headRefOid)`.
   - `gh api --paginate "repos/$REPO/commits/$sha/check-runs?per_page=100" --jq '.check_runs[]'`와 `gh api --paginate "repos/$REPO/commits/$sha/statuses?per_page=100" --jq '.[]'`를 각각 받아 `jq -s`로 `{checks:[…], statuses:[…]}` 하나로 합친다.
   - status는 같은 `context`가 여러 번 올 수 있으므로 가장 최근(API가 최신순으로 줌, 첫 항목) 하나만 센다.
3. **자기 실행 제외는 실행 번호로.** check run의 `details_url`에 `/actions/runs/${{ github.run_id }}/`가 들어 있으면 뺀다. 잡 이름(`merge`)은 호출 쪽 잡 이름이 앞에 붙어 저장소마다 달라서 쓰지 않는다. jq에 `--arg run "$GITHUB_RUN_ID"`로 넘긴다.
4. **판정 규칙** (식의 출력은 `{verdict, failed:[이름]}`):
   - check run: `status != "completed"` → 도는 중. `conclusion`이 `success`·`neutral` → 성공, `skipped`·`cancelled` → 셈에서 뺌, 그 밖(`failure`, `timed_out`, `action_required`, `stale`, `startup_failure`) → 실패.
   - status: `pending` → 도는 중, `success` → 성공, `failure`·`error` → 실패.
   - 순서: 실패가 하나라도 있으면 `failure`(도는 중이 있어도 실패를 먼저 알림) → 도는 중이 있으면 `pending` → 성공이 0개면 `none`(검사 없음, 건너뜀·취소만 있음 포함) → `success`.
5. **판정별 동작**
   - `success`: `gh pr merge "$pr" -R "$REPO" --squash --delete-branch --match-head-commit "$sha"`. 병합 실패 시 지금 댓글 그대로(그 사이 새 커밋이 오면 여기서 막힘).
   - `failure`: 병합하지 않고 `실패한 검사: a, b. 고친 뒤 /approve 를 다시 단다.` 댓글.
   - `pending`, `none`: 병합하지 않고 `검사가 끝나지 않았거나 없다. 검사가 끝난 뒤 /approve 를 다시 단다.` 댓글.
   - 세 경우 모두 `exit 0`(승인 거부는 워크플로 실패가 아님).
6. **기다리지 않는다.** 폴링, `gh pr checks --watch`, `sleep`을 넣지 않는다. 실행기 한 대를 검사와 같이 쓰는 저장소에서 검사가 시작하지 못하기 때문.
7. 권한: App 토큰으로 check run과 status를 읽는다. App에 `checks: read`, `statuses: read`(또는 contents read로 status)가 없으면 API가 403 → `set -e`로 단계 실패. 조용히 `none`으로 떨어지지 않게 `gh api` 실패를 삼키지 않는다(AGENTS.md "미관측을 0으로 내지 않음").

## 시험

`scripts/test_wf_approve_verdict.py`(unittest, 다른 `scripts/test_*.py`와 같은 방식):

- `wf-approve.yml`을 문자열로 읽어 `VERDICT_JQ` 블록을 꺼낸다(못 찾으면 실패, 양성 신호).
- `jq -c --arg run 999 "$식"`에 고정 입력을 넣어 비교한다. `jq`가 없으면 skip이 아니라 실패.
- 경우:
  1. 성공: check 둘 성공 → `success`.
  2. 실패: 하나 `failure`, 하나 도는 중 → `failure`, `failed`에 실패 이름.
  3. 도는 중: 하나 `in_progress`, 하나 성공 → `pending`.
  4. 검사 없음: 빈 입력 → `none`.
  5. 건너뜀만: `skipped`와 `cancelled`만 → `none`.
  6. 자기 실행 제외: `details_url`에 `/actions/runs/999/`인 도는 중 항목 + 성공 하나 → `success`.
  7. status: 같은 context의 최신 `success`, 옛 `pending` → `success`. `error` → `failure`.

CI: 기존에 `scripts/test_*.py`를 돌리는 자리가 있으면 거기에 포함. 없으면 `python -m unittest scripts/test_wf_approve_verdict.py`를 PR 확인 절에 적는다.

## 끝 조건

- 위 시험 일곱 경우 통과.
- 검사 모두 성공한 PR에 `/approve` 한 번으로 병합(병합 뒤 실제 PR 한 건으로 확인).
- 도는 중인 PR에 `/approve` → 병합 안 되고 안내 댓글(실제 PR 한 건으로 확인).

## 하지 않는 것

- 브랜치 보호 설정 변경, 필수 검사 목록 도입.
- 검사가 끝나면 자동으로 다시 병합하는 기능.
