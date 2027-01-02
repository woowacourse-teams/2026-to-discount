# 632. 자동 리뷰를 건너뛰면 PR에 까닭을 남긴다

이슈: https://github.com/woowacourse-teams/2026-to-discount/issues/632
출처 항목: 2027-01-01-review-skipped-without-issue-number.md

## 문제

1. `wf-review.yml` 잡 조건이 `startsWith(head.ref, 'feat/')`이고, "이슈 번호 뽑기"는 `feat/<숫자>-` 꼴이 아니면 로그 한 줄을 찍고 `exit 0`이다. 뒤 단계는 모두 `steps.issue.outputs.num != ''` 조건이라 건너뛰고 검사는 초록이다. 리뷰가 없다는 사실이 PR 화면에 없다.
   - `feat/` 밖 브랜치는 잡 자체가 `skipped`다. 까닭은 역시 PR에 없다.
2. 세션 액션(`claude-code-action`)은 PR 브랜치의 워크플로가 기본 브랜치와 다르면 `Workflow validation failed`로 멈춘다. 그때 "실패하면 PR 댓글"은 "다시 돌리려면 rereview 라벨을 단다"만 적는다. 같은 브랜치에서 rereview는 같은 까닭으로 또 실패한다(#625, #642).

## 바꿀 것 (`.github/workflows/wf-review.yml`만)

### A. 이슈 번호가 없으면 PR에 한 번 댓글

- 잡 조건에서 `startsWith(github.event.pull_request.head.ref, 'feat/') &&`를 뺀다. 같은 저장소, 초안 아님 조건은 그대로.
  - 까닭: 이슈는 "`feat/<이슈 번호>-` 꼴이 아니면"을 말한다. `feat/` 밖 브랜치도 같은 댓글을 받아야 리뷰가 없다는 것이 PR에 보인다.
  - 리뷰 범위는 넓히지 않는다. 번호가 없으면 댓글 단계 말고는 지금처럼 전부 건너뛴다.
  - 비용: `feat/` 밖 PR도 ready_for_review, rereview 때 잡이 한 번 뜬다(빈 HOME, 번호 뽑기, 댓글 단계. checkout 없음).
- "이슈 번호 뽑기"는 번호가 없을 때 로그만 찍고 `exit 0` 그대로(출력 `num`을 비운다).
- 새 단계 `이슈 번호 없으면 PR 댓글`을 "이슈 번호 뽑기" 바로 뒤에 둔다.
  - `if: steps.issue.outputs.num == ''`, env `GH_TOKEN: github.token`, `BRANCH`(잡 env에 이미 있음).
  - 표식 `<!-- wf-review:no-issue -->`를 가진 `github-actions[bot]` 댓글이 이미 있으면 달지 않는다. 작성자까지 보는 까닭: 누구나 같은 글자를 댓글로 달 수 있다(`wf-approve.yml`과 같은 규칙).
    - 조회: `gh api --paginate "repos/$GH_REPO/issues/$PR/comments?per_page=100" --jq '.[]' > "$RUNNER_TEMP/pc.json"`, 판정은 `jq -es 'any(.[]; .user.login == "github-actions[bot]" and ((.body // "") | startswith($mark)))'`.
    - 조회가 실패하면 `echo "::error::PR 댓글을 읽지 못함"; exit 1`. 있는지 모르는 채로 달면 중복, 안 달면 다시 조용해진다. 빨간 잡이 관측 가능한 쪽이다.
  - 본문은 `$RUNNER_TEMP/skip.md`에 쓰고 `--body-file`로 넘긴다(시험이 파일로 읽는다).
    ```
    <!-- wf-review:no-issue -->
    자동 리뷰를 하지 않았다. 까닭: 브랜치 `$BRANCH`가 `feat/<이슈 번호>-` 꼴이 아니다.
    리뷰가 필요하면 다른 리뷰로 대신한다.
    ```
  - 이미 있으면 `echo "까닭 댓글 이미 있음"`만 찍고 `skip.md`를 만들지 않는다.
- "실패하면 PR 댓글"의 조건 `steps.issue.outputs.num != ''`은 그대로 둔다. 번호 없는 경로의 실패(댓글 조회 실패)는 잡 빨강으로 충분하다.
- "재리뷰 라벨 떼기"는 `always()`라 번호 없는 PR에서도 rereview 라벨을 뗀다. 지금과 같다.

### B. 워크플로 검증으로 멈춘 경우의 실패 댓글

#### 판정 신호(구조로)

로그의 `Workflow validation failed` 문구를 찾지 않는다(AGENTS.md "문구가 아니라 구조로"). 아래 셋이 모두 참일 때만 검증 실패로 본다.

1. `steps.claude.outcome == 'failure'`. 세션 단계 자체가 실패했다.
2. `steps.claude.outputs.execution_file`이 비었다. 세션이 한 턴도 돌지 않았다(검증은 세션 실행 전에 일어난다).
3. 리뷰할 커밋(`REVIEW_SHA`)의 `.github/workflows/`가 기본 브랜치 끝과 다르다: `git diff --quiet "origin/$BASE" "$REVIEW_SHA" -- .github/workflows/`가 1.

- 셋 중 하나라도 거짓이거나 판정 명령이 실패하면(fetch 실패 등) 지금 문구 그대로다. 모르면 추측해 적지 않는다.
- **구현자 확인 1(필수):** 고정한 액션 커밋(`a5a423f7…`)의 소스에서 검증 실패가 어디서 나고 그때 `execution_file` 출력이 비는지 본다. 비지 않으면 신호 2를 빼지 말고, 대신 쓸 구조 신호(액션 출력 이름)를 찾는다. 찾지 못하면 B는 구현하지 않고 이슈에 확인한 파일과 줄을 댓글로 남긴다.
- **구현자 확인 2:** 검증 대상이 부르는 쪽(`review-session.yml`)인지, `wf-review.yml`까지인지. 디렉터리 전체를 비교하면 둘 다 덮는다. 대상이 더 좁아도 신호 1, 2가 있어 다른 파일 차이만으로 잘못 판정하지 않는다. 확인한 결과를 주석에 적는다.

#### 두 경우 가르기

PR이 `.github/workflows/` 아래를 바꿨는지: `git diff --name-only "origin/$BASE...$REVIEW_SHA" -- .github/workflows/`(세 점, merge-base와 견줌)가 비지 않음.

- 바꿨음(`changed`): `rereview`로 풀리지 않는다. 기본 브랜치를 합쳐도 PR의 변경이 남기 때문이다.
- 바꾸지 않았음(`stale`): 브랜치가 기본 브랜치의 옛 워크플로를 갖고 있다. 기본 브랜치를 합치면 풀린다.

#### 단계

- 새 단계 `워크플로 검증 판정`(`id: wfcheck`)을 "거부된 도구와 턴 수" 뒤, "실패하면 PR 댓글" 앞에 둔다.
  - `if: failure() && steps.issue.outputs.num != '' && steps.claude.outcome == 'failure'`
  - env `BASE: github.event.pull_request.base.ref`, `EXEC_FILE: steps.claude.outputs.execution_file`.
  - 본문:
    - `[ -z "$EXEC_FILE" ] || exit 0`
    - `git fetch -q --no-recurse-submodules origin "$BASE" || exit 0` (체크아웃의 `origin/$BASE`는 이벤트 때 것이라 다시 받는다)
    - `git diff --quiet "origin/$BASE" "$REVIEW_SHA" -- .github/workflows/` 결과가 0이면 `exit 0`, 1이 아니면(오류) `exit 0`.
    - 바뀐 파일 목록 명령이 실패하면 `exit 0`. 목록이 비지 않으면 `kind=changed`, 비면 `kind=stale`을 `GITHUB_OUTPUT`에.
  - 이 단계는 실패하지 않는다(`exit 0`만). 판정을 못 하면 `kind`가 비고 지금 문구로 간다.
- "실패하면 PR 댓글"에 env `KIND: ${{ steps.wfcheck.outputs.kind }}`를 넘기고 문구를 고른다(`RUN_URL`은 그대로).
  - `changed`:
    `자동 리뷰가 돌지 못했다. 이 PR이 .github/workflows/ 아래를 바꿔 세션 액션의 워크플로 검증(기본 브랜치와 같아야 함)에 걸렸다. rereview 라벨로는 풀리지 않는다. 다른 리뷰로 대신하고 /approve 를 단다. 로그: $RUN_URL`
  - `stale`:
    `자동 리뷰가 돌지 못했다. 이 브랜치의 .github/workflows/ 가 기본 브랜치보다 옛것이라 세션 액션의 워크플로 검증에 걸렸다. 브랜치에 기본 브랜치를 합쳐 push한 뒤 rereview 라벨을 단다. 로그: $RUN_URL`
  - 그 밖(빈 값): 지금 문구 `리뷰 세션이 실패했다. 로그: $RUN_URL . 다시 돌리려면 rereview 라벨을 단다.` 그대로.
- `changed`에서 `/approve`는 `wf-approve.yml`이 "이 커밋을 본 자동 리뷰가 없다"로 한 번 보류하고, 같은 커밋에서 한 번 더 달면 병합한다(106~137행). 문구에 "두 번"을 적지 않는다. 보류 댓글이 그 안내를 이미 한다.

## 번지는 범위 (CHANGE-PROPAGATION)

- 15절: 자동 리뷰의 첫 줄, 작성자, `commit_id`를 바꾸지 않는다. 새 댓글은 PR 이슈 댓글이지 리뷰가 아니라 `wf-approve.yml`, `wf-result-comment.yml`, "앞 리뷰 입력 준비"의 고르기(`pulls/<PR>/reviews`)에 잡히지 않는다. 고칠 것 없음.
  - `wf-approve.yml` 118행 문구 `(받으려면 rereview 라벨, feat/ 브랜치만)`은 번호 없는 브랜치에는 이제 A의 댓글이 보이므로 틀리지 않는다. 그대로 둔다.
- 17절(origin 주소 되돌리기): `always()`라 번호 없는 PR에서도 돈다. checkout이 없어 작업 폴더에 git 저장소가 없으면 `|| true`로 지나간다. 개수 1 유지.
- 빈 HOME 단계(435행 묶음): 손대지 않는다.
- tracker도 `wf-review.yml`을 `workflow_call`로 부른다. `inputs`, `secrets`, 부르는 쪽 권한(`pull-requests: write`)은 그대로라 tracker 호출자는 고칠 것 없음. tracker의 `feat/` 밖 PR에도 A의 댓글이 달린다. 리뷰 포인트로 묻는다.
- 새 묶음은 만들지 않는다. 실패 댓글은 `wf-review.yml` 한 곳에만 있다.

## 시험 (`scripts/test_wf_shell_steps.py`)

기존 `step()`, `run()`, `step_keys()`로 단계를 꺼내 돌린다.

1. `ReviewNoIssueCommentTest`
   - 표식 댓글이 없을 때: `skip.md`에 표식과 브랜치 이름이 있고, gh 호출에 `pr comment`가 한 번 있다(양성 신호).
   - 작성자 `github-actions[bot]`의 표식 댓글이 있을 때: `pr comment` 호출이 없다. 같은 표식을 다른 사람이 단 경우는 댓글이 달린다.
   - 댓글 조회가 실패(종료 코드 1)하면 단계 종료 코드가 0이 아니고 `pr comment` 호출이 없다.
   - `run()`은 `fail.md`만 읽으므로 `skip.md`는 `RUNNER_TEMP`를 시험이 만든 임시 폴더로 넘겨 읽는다(`ReviewPostTest`와 같은 방식).
2. `ReviewFailCommentTest`: "실패하면 PR 댓글"을 `KIND=changed`, `KIND=stale`, `KIND=`로 돌린다.
   - 세 `fail.md`가 서로 다르다.
   - `changed`에 `/approve`가 있고 `rereview 라벨을 단다`가 없다. `stale`에 `합쳐`와 `rereview`가 있다. 빈 값은 지금 문구와 같다.
3. `WorkflowCheckTest`: `GitCase`로 base와 PR 저장소를 만들어 "워크플로 검증 판정"을 돌린다.
   - PR이 `.github/workflows/x.yml`을 바꿈 → `kind=changed`.
   - PR은 안 바꿨고 base가 뒤에 바꿈 → `kind=stale`.
   - 워크플로가 같음 → `kind` 없음.
   - `EXEC_FILE`이 비지 않음 → `kind` 없음.
   - fetch 실패(없는 base) → 종료 코드 0, `kind` 없음.
4. 연결: `step_keys('wf-review.yml', '실패하면 PR 댓글')`의 env `KIND`가 `${{ steps.wfcheck.outputs.kind }}`이고, `id: wfcheck`가 한 번만 있다. "워크플로 검증 판정" env `EXEC_FILE`이 `${{ steps.claude.outputs.execution_file }}`.
5. 잡 조건: 정규식으로 `review` 잡의 `if`에 `startsWith`가 없고 `head.repo.full_name`, `draft` 조건은 남아 있다.

## 확인

1. `python3 scripts/test_wf_shell_steps.py` 통과.
2. 병합 뒤 번호 없는 시험 브랜치(예: `feat/no-number`)로 PR을 열어 초안을 풀고, rereview를 한 번 더 단다. 까닭 댓글이 한 개(끝 조건 1).
3. 병합 뒤 처음 자동 리뷰가 도는 `feat/<번호>-` PR에 리뷰가 지금처럼 달린다(끝 조건 2).
4. **미확인:** 검증 실패 실제 경로. 워크플로를 바꾸는 다음 PR에서 실패 댓글이 `changed` 문구인지 본다.

## 하지 않는 것

- 번호 없는 브랜치까지 리뷰하지 않는다.
- 세션 액션의 검증을 우회하지 않는다.
- `wf-approve.yml`, `review-session.yml`은 고치지 않는다.

## 변경 이력

- 2027-01-02 구현: B(워크플로 검증 실패 댓글)는 구현하지 않았다. 구현자 확인 1의 결과, 설계의 판정 신호가 성립하지 않는다.
  - 고정 액션 커밋 `a5a423f7…`의 `src/entrypoints/run.ts` 179~183행: 검증 건너뜀(`WorkflowValidationSkipError`)은 `skipped_due_to_workflow_validation_mismatch` 출력을 쓰고 `return`한다. 세션 단계는 실패가 아니라 성공으로 끝난다(`core.setFailed` 없음). 신호 1(`steps.claude.outcome == 'failure'`)이 거짓이다.
  - `action.yml` 169~190행 `outputs:`에 그 출력이 없다(`conclusion`, `execution_file`, `branch_name`, `github_token`, `structured_output`, `session_id`만). 워크플로 쪽에서 구조로 읽을 수 없다.
  - 실제 실패 자리는 뒤의 "리뷰 등록"(`리뷰 파일 없음`)이다. 신호를 새로 세우려면 설계 갱신이 필요해 남겨 둔다(인계 댓글 참고).
  - A(이슈 번호 없으면 PR 댓글)와 그 시험만 구현했다. 끝 조건 1, 2가 대상이고 끝 조건 3의 "검증으로 건너뛴 두 경우" 시험은 B와 함께 남는다.
- 2027-01-02 B 구현: 위 B 절의 판정 신호와 새 단계를 아래로 바꾼다.
  - 신호: `steps.claude.outcome == 'success'`이고 `execution_file`이 비었다. 같은 커밋의 `run.ts`에서 세션을 돌리지 않고 성공으로 끝나는 길은 검증 건너뜀과 프롬프트 없음 둘뿐이고, 이 워크플로는 프롬프트를 늘 넘긴다. 로그 문구는 읽지 않는다. 액션 커밋을 올리면 이 전제를 다시 확인한다.
  - 가르기: PR이 바꾼 파일(`pulls/<PR>/files`)에 부르는 워크플로(`GITHUB_WORKFLOW_REF`에서 뽑음)나 `wf-review.yml`이 있으면 `/approve` 안내, 없으면 기본 브랜치 병합 안내. 다른 워크플로만 바꾼 PR은 기본 브랜치 병합으로 풀린다.
  - 단계를 따로 두지 않고 `실패하면 PR 댓글` 안에서 판정한다. `git fetch`와 `git diff`가 필요 없다. 바뀐 파일을 못 읽으면 지금 문구 그대로다.
  - 시험: `ReviewFailCommentTest` 4건. 위 시험 절의 2~4번(`WorkflowCheckTest`, `wfcheck` 연결)을 대신한다.
- 2027-01-02 리뷰 반영: B 절의 `changed` 문구와 "한 번 보류하고, 한 번 더 달면 병합한다"는 설명은 같은 커밋에서는 틀리다. 검증에 걸린 커밋에는 `run / review` 실패가 남고, `wf-approve.yml`은 실패한 검사를 보류보다 먼저 거절한다(#601). #625와 #642에서 `/approve`가 통한 것은 그 뒤 새 커밋이 올라가서다. 문구를 "새 커밋이 올라간 뒤 `/approve`, 없으면 사람이 직접 병합"으로 바꿨다. 이슈 본문의 "`/approve`를 단다"도 이것으로 대신한다.
  - `wf-approve.yml`의 보류 문구에 리뷰 워크플로를 바꾼 PR은 자동 리뷰를 받을 수 없다는 것을 더했다. 판정은 바꾸지 않았다.
