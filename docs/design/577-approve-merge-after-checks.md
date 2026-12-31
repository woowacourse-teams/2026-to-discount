# 577. /approve는 검사가 끝나고 성공한 PR만 병합한다

이슈: [#577](https://github.com/woowacourse-teams/2026-to-discount/issues/577)

## 문제

`.github/workflows/wf-approve.yml`(PR 댓글 `/approve`로 병합하는 정본 워크플로, mono와 tracker가 같이 부름)은 첫 줄과 권한만 보고 `gh pr merge --squash --delete-branch`를 부른다. 브랜치 보호가 없는 저장소에서는 검사가 도는 중이거나 실패한 PR도 병합된다.

## 변경 묶음

`docs/CHANGE-PROPAGATION.md`에 `wf-approve.yml` 묶음은 없다. 호출하는 쪽(mono와 tracker의 `/approve` 호출 워크플로)은 `uses:`로 정본을 부르기만 하므로 함께 고칠 자리가 없다. 입력(`runner`)과 비밀값은 바꾸지 않는다.

## 결정

1. **판정은 `jq` 식 하나, 워크플로 안에 둔다.** 재사용 워크플로는 호출 저장소(tracker)에서 돌아 mono의 `scripts/`를 읽을 수 없다(체크아웃 단계가 없음). 그래서 식을 `wf-approve.yml`의 한 단계 `env.VERDICT_JQ`에 문자열로 두고, 시험은 그 문자열을 YAML에서 꺼내 고정 입력에 돌린다.
2. **입력은 head 커밋의 check run(검사 실행)만.** 커밋 상태(status)는 읽지 않는다(변경 이력 2026-12-25).
   - `pr=$(…)` 다음에 `sha=$(gh pr view "$pr" --json headRefOid -q .headRefOid)`.
   - `gh api --paginate "repos/$REPO/commits/$sha/check-runs?per_page=100" --jq '.check_runs[]'`를 파일로 받아 `jq -c -s --arg run … "{checks: .} | $VERDICT_JQ"` 한 번으로 합치고 판정한다. 파이프로 jq를 둘 부르면 기본 셸에 `pipefail`이 없어 앞쪽 실패가 빈 판정이 된다.
3. **자기 실행 제외는 실행 번호로.** check run의 `details_url`에 `/actions/runs/${{ github.run_id }}/`가 들어 있으면 뺀다. 잡 이름(`merge`)은 호출 쪽 잡 이름이 앞에 붙어 저장소마다 달라서 쓰지 않는다. jq에 `--arg run "$GITHUB_RUN_ID"`로 넘긴다.
4. **판정 규칙** (식의 출력은 `{verdict, failed:[이름]}`):
   - check run: `status != "completed"` → 도는 중. `conclusion`이 `success`·`neutral` → 성공, `skipped` → 셈에서 뺌, `cancelled` → 같은 이름의 성공한 check run이 있으면 셈에서 뺌(같은 커밋에서 다시 돌려 통과), 없으면 도는 중, 그 밖(`failure`, `timed_out`, `action_required`, `stale`, `startup_failure`) → 실패.
   - 순서: 실패가 하나라도 있으면 `failure`(도는 중이 있어도 실패를 먼저 알림) → 도는 중이 있으면 `pending` → 성공이 0개면 `none`(검사 없음, 건너뜀만 있음 포함) → `success`.
5. **판정별 동작**
   - `success`: `gh pr merge "$pr" -R "$REPO" --squash --delete-branch --match-head-commit "$sha"`. 병합 실패 시 지금 댓글 그대로(그 사이 새 커밋이 오면 여기서 막힘).
   - `failure`: 병합하지 않고 `실패한 검사: a, b. 고친 뒤 /approve 를 다시 단다. 실패가 예상된 검사라면 사람이 직접 병합한다.` 댓글(워크플로 파일을 바꾸는 PR은 자동 리뷰가 늘 실패로 남는다).
   - `pending`, `none`: 병합하지 않고 `검사가 끝나지 않았거나 없다. 검사가 끝난 뒤 /approve 를 다시 단다.` 댓글.
   - 세 경우 모두 `exit 0`(승인 거부는 워크플로 실패가 아님).
   - 그 밖의 값(빈 값 포함): 판정값을 찍고 `exit 1`. 판정을 못 얻은 것을 '검사 없음'으로 내지 않는다.
6. **기다리지 않는다.** 폴링, `gh pr checks --watch`, `sleep`을 넣지 않는다. 실행기 한 대를 검사와 같이 쓰는 저장소에서 검사가 시작하지 못하기 때문.
7. 권한: App 토큰으로 check run을 읽는다. App 권한에 `checks: read`가 있음은 확인됨(이슈 댓글 2026-12-25). 못 읽으면 API가 403 → `set -e`로 단계 실패. 조용히 `none`으로 떨어지지 않게 `gh api` 실패를 삼키지 않는다(AGENTS.md "미관측을 0으로 내지 않음").

8. **자동 리뷰는 한 번 묻는다(2027-01-01).** 검사가 `success`여도 head 커밋의 마지막 자동 리뷰 첫 줄이 정확히 `리뷰: 지적 없음`이 아니면 병합하지 않고 남은 것과 리뷰 링크를 댓글로 단다. 같은 커밋에서 다시 `/approve`하면 병합한다. 지적을 반영하지 않기로 한 것도 이 두 번째 댓글로 남는다.
   - 보류한 적이 있는지는 App이 단 댓글 맨 앞의 숨은 표식 `<!-- approve-hold:<head sha>:<본 리뷰 번호, 없으면 none> -->`로 안다. 커밋이 바뀌거나 새 리뷰가 달리면 표식이 안 맞아 다시 묻는다. 작성자가 App이 아니면 믿지 않는다.
   - 리뷰가 원래 돌지 않는 PR(`feat/` 밖 브랜치, 외부 포크)도 같은 규칙이다. 예외를 두면 리뷰가 도는 조건(`wf-review.yml`의 `if`)을 여기에 한 벌 더 적어야 하고, 둘이 어긋나면 리뷰 없는 커밋이 말없이 병합된다. 대가는 `/approve` 한 번이다.
   - 리뷰 세션이 도는 중이거나 실패한 PR은 결정 4의 검사 판정에서 먼저 걸린다.
   - 리뷰나 댓글을 못 읽으면 병합하지 않고 다시 달라는 댓글을 남긴 뒤 단계를 실패시킨다.

## 시험

`scripts/test_wf_approve_verdict.py`(unittest, 다른 `scripts/test_*.py`와 같은 방식):

- `wf-approve.yml`을 문자열로 읽어 `VERDICT_JQ` 블록을 꺼낸다(못 찾으면 실패, 양성 신호).
- `jq -c --arg run 999 "$식"`에 고정 입력을 넣어 비교한다. `jq`가 없으면 skip이 아니라 실패.
- 경우:
  1. 성공: check 둘 성공 → `success`.
  2. 실패: 하나 `failure`, 하나 도는 중 → `failure`, `failed`에 실패 이름.
  3. 도는 중: 하나 `in_progress`, 하나 성공 → `pending`.
  4. 검사 없음: 빈 입력 → `none`.
  5. 건너뜀만: `skipped`만 → `none`.
  6. 자기 실행 제외: `details_url`에 `/actions/runs/999/`인 도는 중 항목 + 성공 하나 → `success`.
  7. (status 시험은 뺀다. 대신) 건너뜀과 성공이 섞이면 → `success`.
  8. 취소 + 다른 검사 성공: `pytest` 취소 + `review` 성공 → `pending`.
  9. 취소 뒤 다시 돌려 성공: `pytest` 취소 + `pytest` 성공 → `success`.
  10. 취소만: `pytest` 취소 → `pending`.
  11. 중립만: `neutral`만 → `success`.
  12. 그 밖은 실패: `timed_out`, `action_required`, `success` → `failure`, `failed`는 앞의 두 이름 순서대로.

시험은 워크플로와 같게 check run 객체 줄들을 `jq -s '{checks: .} | 식'` 한 번으로 돌린다.

`scripts/test_wf_approve_hold.py`는 "병합" 단계를 꺼내 가짜 `gh`와 함께 bash로 돌려 결정 8을 본다(통과, 보류, 커밋 바뀜, 남이 단 표식, 읽기 실패).

CI: 기존에 `scripts/test_*.py`를 돌리는 자리가 있으면 거기에 포함. 없으면 `python -m unittest scripts/test_wf_approve_verdict.py`를 PR 확인 절에 적는다.

## 끝 조건

- 위 시험 열두 경우 통과.
- 검사 모두 성공한 PR에 `/approve` 한 번으로 병합(병합 뒤 실제 PR 한 건으로 확인).
- 도는 중인 PR에 `/approve` → 병합 안 되고 안내 댓글(실제 PR 한 건으로 확인).

## 하지 않는 것

- 브랜치 보호 설정 변경, 필수 검사 목록 도입.
- 검사가 끝나면 자동으로 다시 병합하는 기능.

## 변경 이력

- 2026-12-25: 이슈 댓글 반영. 커밋 상태(status)는 읽지 않고 check run만 본다(App에 `statuses` 권한이 없어 403으로 모든 `/approve`가 멈춘다). 결정 2, 4, 7과 시험 7번에서 상태 부분을 뺐다. 실패 댓글에 "실패가 예상된 검사라면 사람이 직접 병합한다"를 덧붙였다. 시험 파일은 pytest가 아니라 unittest이며 jq CLI가 있어야 한다.
- 2026-12-25: PR #578 리뷰 반영. `cancelled`를 셈에서 무조건 빼면 시험이 취소되고 자동 리뷰만 성공한 커밋이 병합된다. 같은 이름의 성공한 check run이 있을 때만 빼고, 없으면 도는 중으로 본다. 결정 4와 시험 5, 8~10을 고쳤다.
- 2026-12-25: PR #578 리뷰 반영(2회째). 판정을 jq 한 번으로 하고, `pending`·`none`만 안내 댓글, 그 밖의 값은 단계 실패로 둔다(결정 2, 5). 시험 11, 12를 더했다. 119 as-built 단계표 8번에 "검사가 모두 끝나고 성공했을 때만 병합"을 더했다.
- 2027-01-01: 결정 8을 더했다. 검사만 보면 자동 리뷰의 지적이 남은 PR이 그대로 병합된다.
