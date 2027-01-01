# 설계 #629: 세션 워크플로의 커밋 보관, push, 리뷰 등록 단계를 셸 시험으로 박는다

## 한 줄

`scripts/test_wf_shell_steps.py`에 "세션 커밋 보관", "브랜치 push", "리뷰 등록" 단계의 실패 경로 시험을 더한다. 단계 본문은 기존 `step()`으로 워크플로 파일에서 꺼내 실제 bash, 실제 git 저장소, 가짜 gh로 돌린다. 워크플로 파일은 고치지 않는다.

## 배경

- 2026-12-18 뒤 시험 없이 병합된 PR은 모두 워크플로 파일 변경이다(#531, #565, #566, #569, #573, #606, #608). 같은 기간 세션 워크플로 고장 다섯 건(#531, #565, #569, #601, #606).
- 세 단계는 `docs/CHANGE-PROPAGATION.md` 18절(실패한 세션의 커밋 push), 20절(실패 댓글 까닭 줄), 15절 끝(리뷰 등록 `commit_id`)에 걸려 있고 모두 "막는 것: 없다"다.

## 번지는 범위 (CHANGE-PROPAGATION)

- **18절**: 자리는 `wf-design.yml`, `wf-implement.yml`, `wf-reflect.yml`의 보관, 두 번째 checkout, push 세 단계. 이번에 세 파일 모두 시험한다. 절반만 시험하면 나머지 파일의 되돌림을 못 잡는다.
- **20절**: `dirty`(보관 단계)와 실패 댓글의 `PUSH_OK`를 읽는 쪽. 보관 단계의 `dirty`, `n` 출력과 실패 댓글의 "올렸다" 문장 조건만 이번에 넣는다. `denied`, `read`(거부된 도구와 턴 수)는 이번 할 일(보관, push, 리뷰 등록)이 아니라 넣지 않는다. 후속 후보.
- **15절 리뷰 등록**: `commit_id`가 `REVIEW_SHA`여야 한다는 계약을 요약 재등록 경로에서도 시험한다.
- 시험이 생기면 18절과 20절(보관, push 부분)의 "막는 것"을 `scripts/test_wf_shell_steps.py`로 고친다. 문서 변경도 이 PR에 넣는다.

## 만지는 경로

- `scripts/test_wf_shell_steps.py`
- `docs/CHANGE-PROPAGATION.md`

## 설계

### 1. 가짜 gh 확장: `--input` 본문으로 응답 고르기

"리뷰 등록"은 같은 인자(`api -X POST repos/o/r/pulls/8/reviews --input req.json -q .commit_id`)로 두 번 부른다. 인자만으로는 첫 호출(줄 댓글 포함)과 둘째 호출(요약)을 가를 수 없다.

- `run()`의 가짜 gh가 인자에 `--input <파일>`이 있으면 그 파일 내용을 로그(`calls`)에 한 줄 JSON으로 덧붙이고, `case` 매칭 대상도 `"$* <입력 내용>"`으로 한다.
- 기존 시험은 `--input`을 쓰지 않으므로 동작이 같다. 기존 시험을 모두 다시 돌려 확인한다.
- 줄 댓글 거부(422)는 응답 키 `"side"`(첫 요청에만 있는 필드)에 종료 코드 1로 준다. 구조로 가른다. 문구로 가르지 않는다.

### 2. 세션 커밋 보관 (`KeepCommitsTest`)

세 워크플로 각각(`subTest`)에 대해 임시 git 저장소(main에서 갈라진 `feat/7-x`)를 만들고 단계를 돌린다.

- **세션이 실패해도 커밋이 보관된다**: 커밋 2개 + 커밋 안 된 파일 1개인 상태에서 단계 rc 0, `GITHUB_OUTPUT`에 `branch=feat/7-x`, `$RUNNER_TEMP/patches/*.patch`가 2개. implement, reflect는 `n=2`, `dirty=1`, `uncommitted.diff`가 비어 있지 않다. (세션 실패 여부는 단계 본문에 없다. 실패 뒤에도 이 단계가 도는지는 아래 `if:` 시험이 맡는다.)
- **새 커밋 없음**: design은 rc≠0("새 커밋 없음"), implement, reflect는 rc 0이고 `branch=`가 없다(push 건너뜀). 양성 신호로 `n=0`이 적혔는지 본다.
- **브랜치 이름이 틀림**: `main`, `fix/7-x` 등에서 rc≠0, `branch=` 없음, 패치 없음.
- design 전용: `PREV`가 있는데 브랜치가 다르면 rc≠0. `PREV`가 있으면 `START..HEAD`만 패치(이번 실행 커밋 1개).
- 환경: design은 `PREV`, `START`, `ISSUE=7`, `origin/main`은 `update-ref`로 만든다. implement, reflect는 `BRANCH`, `START`.

### 3. `if:` 조건 (18절 "막는 것")

- 각 파일에서 "세션 커밋 보관", 그 뒤 첫 `uses: actions/checkout`, "브랜치 push"의 `if:` 줄에 `!cancelled()`가 있고, design의 "초안 PR 만들기" `if:`에는 `cancelled()`가 없다. 정규식으로 단계 머리를 찾는다(`step()`과 같은 방식의 작은 도우미 `cond(workflow, name)`).

### 4. 브랜치 push (`PushTest`)

origin 역할의 bare 저장소, 패치를 만든 작업 저장소, 두 번째 checkout 역할의 클론을 만든다. 패치는 2절 단계를 먼저 돌려 만든다(패치 파일 꼴을 시험이 따로 만들지 않는다).

- **성공(양성 신호)**: rc 0, bare 저장소의 `refs/heads/feat/7-x`가 패치 적용 뒤 HEAD와 같다. 이 시험이 없으면 "거부 시험 rc≠0"이 환경 문제로도 초록이 된다.
- **push 거부**: bare 저장소에 `pre-receive` 훅(`exit 1`)을 둔다. rc≠0이고 원격 ref가 없다(또는 바뀌지 않았다).
- **패치 충돌**: 클론의 브랜치가 그사이 같은 줄을 바꿨으면 `git am`이 실패해 rc≠0, push 안 됨.
- 구조 문서 재생성 분기는 클론에 `scripts/generate_project_structure.py`가 없으면 건너뛴다. 시험 저장소에는 두지 않는다.
- design은 `B`, implement, reflect는 `BRANCH`, `START`(클론 HEAD)를 준다. `GITHUB_SERVER_URL`은 안 쓴다.

### 5. push 거부가 성공으로 적히지 않는다 (`FailCommentPushTest`)

`wf-implement.yml`, `wf-reflect.yml`의 "실패하면 blocked 라벨과 원인 댓글"을 `SESSION=failure`, `PUSHED=2`로 돌린다.

- `PUSH_OK=success`: `fail.md`에 `커밋 2개를 올렸다`가 있다(양성 신호).
- `PUSH_OK=failure`, `PUSH_OK=`(빈 값, 건너뜀): `fail.md`에 `올렸다`가 없고 실패 안내 문장이 있다.
- design의 실패 댓글 단계도 같은 꼴이면 함께 넣는다. 구현자는 `PUSH_OK`를 읽는지 먼저 본다. 읽지 않으면 빼고 그 사실을 PR에 적는다.

### 6. 리뷰 등록 (`ReviewPostTest`)

`$RUNNER_TEMP/review.json`을 쓰고 `REVIEW_SHA`, `PR=8`로 돌린다. `git rev-parse HEAD`를 부르므로 cwd는 임시 git 저장소.

- **줄 댓글 성공**: 첫 POST 응답 `{sha}`, rc 0, POST 1번, 입력에 `comments` 2건과 `side: RIGHT`, `commit_id == REVIEW_SHA`.
- **줄 댓글 거부 → 요약 리뷰**: `"side"` 키에 rc 1. 결과 rc 0, POST 2번, 둘째 입력에 `comments` 키가 없고 body에 summary와 `` - `f.txt:2` `` 꼴 줄이 들어 있으며 `commit_id == REVIEW_SHA`. 로그에 `줄 단위 등록 실패, 요약으로 등록`.
- **둘 다 거부**: rc≠0(리뷰 없이 성공으로 끝나지 않는다).
- **입력 없음**: `review.json` 없음, 빈 파일, `summary`가 문자열이 아님, `REVIEW_SHA` 빈 값 → rc≠0, POST 0번.
- `comments` 키 없는 review.json: 첫 POST가 빈 목록으로 가고 rc 0.

## 시험

- `python3 -m unittest scripts/test_wf_shell_steps.py`가 초록. 기존 시험도 그대로 초록.
- 되돌림 확인(구현자가 손으로 한 번, PR에 결과 적기): push 단계의 `git push`에 `|| true`를 붙이면 `PushTest` 거부 시험이, 리뷰 등록의 요약 재등록 줄을 지우면 `ReviewPostTest`가, design 보관 `if:`에서 `!cancelled() && `를 지우면 3절 시험이 빨개진다. 확인 뒤 되돌린다.
- CI에서 이 파일을 도는 자리가 있는지 `WORKFLOW.md` §5와 `.github/workflows`에서 확인하고, 없으면 PR에 적는다(추가는 이 이슈 밖).

## 하지 않는 것

- 워크플로 파일 수정. 시험이 기존 단계의 결함을 드러내면 시험을 `expectedFailure`로 두지 말고 PR에 적고 멈춘다.
- "거부된 도구와 턴 수"(`denied`, `read`) 시험. 20절 후속 후보.
