# 607 세션 워크플로의 인계 전달, 실패와 남은 지적 표시

이슈: [#607](https://github.com/woowacourse-teams/2026-to-discount/issues/607). 출처 #606.

## 요지

설계 세션의 `인계:` 댓글을 구현, 리뷰 입력에 넣는다. 구현 인계 확인은 이번 실행에서 생긴 댓글만 센다. 결과 댓글의 "남은 리뷰 지적"은 head 커밋 자동 리뷰의 첫 줄로 보인다. 리뷰 실패는 PR 댓글로, 반영의 영역 라벨 없음은 실패로 드러낸다. 턴 상한을 올린다. 권한과 허용 도구는 그대로, 새 워크플로 파일은 없다.

## 번지는 범위

- `docs/CHANGE-PROPAGATION.md` 15절(댓글 입력 권한 판정): 다섯 파일이 같은 권한 조각을 쓴다. 이번에 implement, review, reflect를 고친다. 권한 조각은 그대로 두고, **세션 계정(`claude[bot]`)의 `인계:` 댓글을 한 건 더 넣는 조각**을 덧붙인다. design, summary는 손대지 않는다: design은 설계 전 단계라 앞선 인계가 없고, summary 입력은 이번 범위가 아니다(남은 일에 적는다).
- 같은 절에 "세션 인계 댓글은 작성자 `claude[bot]` 하나만 예외로 받는다"를 한 줄 덧붙인다. 같은 커밋에서 고친다.
- 363절 묶음(`DENIED` 등)은 건드리지 않는다.

## 할 일별 설계

### 1. 구현, 리뷰 입력에 설계 인계 (`wf-implement.yml` "이슈 입력 준비", `wf-review.yml` "리뷰 입력 준비")

원인: `select(.user.login | IN($ok[]))`의 `$ok`는 collaborators 권한 조회 결과라 `claude[bot]`이 빠진다.

바꿈: 권한자 댓글 뒤에 절 하나를 덧붙인다.

```
echo "## 마지막 세션 인계 댓글"
jq -r '[.[] | select(.user.login == "claude[bot]" and (.body | startswith("인계:")))] | last | .body // "(없음)"' "$RUNNER_TEMP/ic.json"
```

- 작성자를 `claude[bot]` 하나로 고정한다. 아무나 `인계:`로 시작하는 댓글을 달아 입력에 끼우는 길을 막는다.
- "마지막"만 넣는다. 반영 뒤 재구현 등에서 앞 인계가 쌓여도 입력이 커지지 않는다.
- 없으면 `(없음)`으로 적는다. 비어 있는 절과 "안 읽음"을 구분한다(AGENTS.md 먼저 알 것 1).
- review는 이슈 댓글 파일을 이미 받는다(`ic.json`). 같은 조각을 쓴다.

### 2. 반영 입력의 `인계:`, `반영:` 작성자 (`wf-reflect.yml` 185~191줄)

지금은 작성자 조건이 없다. 바꿈: 두 jq에 `.user.login == "claude[bot]"`을 더한다. 반영 세션 수 세기(82, 328줄)와 같은 기준이다.

### 3. 구현 인계 확인을 이번 실행 기준으로 (`wf-implement.yml` 335줄)

- 세션 시작 직전 단계 출력으로 `started=$(date -u +%Y-%m-%dT%H:%M:%SZ)`를 남긴다.
- 확인은 `select(.user.login == "claude[bot]" and (.body|startswith("인계:")) and .created_at >= $s)`로 센다.
- GitHub `created_at`은 같은 형식(UTC, 초)이라 문자열 비교가 된다. 러너 시계 차이로 놓치지 않게 시작 시각에서 60초를 뺀다. 이 틈에 설계 인계가 들어올 일은 없다(설계 인계 뒤 3분 무응답 + 분기 100초를 지나야 구현이 돈다, asbuilt 31줄).
- 결과: 구현이 인계를 안 남기면 기존 실패 처리(blocked와 원인 댓글)로 간다. **그동안 설계 인계 덕에 통과하던 실행이 `blocked`로 드러날 수 있다.** PR 본문에 적는다.

### 4. 결과 댓글의 남은 지적 (`wf-result-comment.yml` 48~50줄)

미해결 스레드 수 대신 head 커밋의 자동 리뷰를 읽는다.

```
rv=$(gh api "repos/$REPO/pulls/$pr/reviews" --paginate -q --arg sha "$sha" ...)
```

- 고르기: `commit_id == $sha` 이고 `user.login == "github-actions[bot]"`(리뷰 등록은 `github.token`, wf-review 151줄)이고 본문 첫 줄이 `리뷰: `로 시작하는 것 중 마지막.
- 쓰기: 있으면 `남은 리뷰 지적: <첫 줄에서 "리뷰: " 뒤>`(예: `지적 3건`, `지적 없음`). 없으면 `남은 리뷰 지적: 리뷰 없음`.
- 조회가 실패하면 `리뷰 조회 실패`로 쓴다. 0건과 섞지 않는다.
- `--paginate`와 `-q`는 페이지마다 따로 적용되므로 결과를 `tail -1`로 고르지 않고, 전체를 받아 `jq -s 'add'`로 합친 뒤 고른다.
- result-comment는 tracker도 같이 부른다. tracker의 리뷰 등록자도 같은 워크플로라 같은 계정이다.

### 5. 리뷰 실패 댓글 (`wf-review.yml`)

끝에 단계 하나를 더한다: `if: failure() && steps.issue.outputs.num != ''`. 실패한 단계 이름(`wf-summary.yml` 183~185줄 방식, 실행의 jobs API에서 `conclusion == "failure"`인 첫 단계)과 실행 주소를 `gh pr comment "$PR" --body-file`로 단다. 권한은 기존 `pull-requests: write`면 된다(없으면 이 PR에서 권한을 넓히지 않고 인계에 적는다). blocked는 달지 않는다: 리뷰는 재리뷰 라벨로 다시 돌 수 있다.

### 6. 반영의 영역 라벨 없음 (`wf-reflect.yml` 102~107줄)

- 영역 라벨 없음: 댓글을 단 뒤 `exit 1`. 구현(#605, implement 110줄)과 같다. 뒤 단계는 `agent` 조건이라 blocked는 붙지 않는다.
- `collect`: PR 댓글을 지우고 `echo "collect: 로컬 러너 몫"`만 남긴다. 정상 종료.

### 7. 턴 상한

| 파일 | 지금 | 바꿈 |
| --- | --- | --- |
| `wf-implement.yml` 256줄 | 80 | 150 |
| `wf-reflect.yml` 254줄 | 60 | 120 |
| `wf-summary.yml` 148줄 | 20 | 30 |

리뷰(40)는 이슈에 없어 그대로 둔다.

### 8. asbuilt 단계표 (`docs/design/119-dev-workflow-asbuilt.md` 9~19줄)

- 5 구현: "로컬 대화형 세션(사람이 지켜봄)" → "로컬 비대화형 세션 또는 클라우드 세션".
- 6 리뷰: 사람 → "자동: 초안 해제 때 리뷰 세션(`wf-review.yml`), 첫 줄 `리뷰: 지적 N건`. 사람 리뷰와 CodeRabbit은 덧붙임".
- 8 병합 승인: 자동 병합 경로의 실제 조건은 구현자가 `wf-approve.yml`과 자동 진행 워크플로를 읽고 그대로 적는다. 문서로 짐작해 적지 않는다.
- 2 설계, 5 구현의 "남나" 칸에 "다음 단계 입력에 마지막 `인계:`가 들어감"을 덧붙인다.

## 설계 변동(PR #608 리뷰 반영)

- 1, 2의 `인계:` 작성자: `claude[bot]` 하나 → `claude[bot]` 또는 쓰기 권한자. 로컬 구현 세션은 사용자 계정으로 `인계:`를 달아, `claude[bot]`만 고르면 리뷰와 반영 입력에 설계 인계가 나오고 구현 인계는 빠졌다(#607 구현 인계 작성자 `nn98`). 외부인 댓글은 여전히 고르지 않는다. 반영은 이슈 댓글 작성자로 권한을 따로 판정한다(`iok`). `반영:`은 `claude[bot]`만 그대로 둔다(로컬은 반영을 하지 않는다). 구현 입력(`wf-implement.yml`)은 설계 인계를 넘기는 자리라 `claude[bot]` 그대로 둔다.
- 4의 다시 쓰는 때: `result-comment.yml`의 `workflow_run` 목록에 `review-session`을 더한다. 리뷰가 검사보다 늦게 등록되면 '리뷰 없음'으로 남았다. tracker 호출자는 이 저장소 밖이라 따로 옮긴다.
- 5의 실패 단계 이름: 뺀다. jobs API는 `actions: read`가 필요한데 `review-session.yml`에 없다. 권한을 넓히지 않고 실행 주소만 적는다.
- 4의 고르기(head 1dbca637 따로 리뷰): head 리뷰가 없으면 `"" | split("\n")[0]`이 null이라 `sub`가 오류를 내고 결과 댓글 전체가 안 써졌다. `(split("\n")[0] // "")`로 받는다. `gh … | jq …`는 pipefail이 없어 gh 실패를 못 잡았다. gh 결과를 먼저 변수로 받고 jq를 따로 돌린다. gh나 jq가 실패하면 `리뷰 조회 실패`다.
- 리뷰 등록 커밋: 이벤트의 `head.sha` → diff를 받을 때의 head. diff 앞뒤로 head를 읽어 같을 때만 쓰고, 세 번 어긋나면 멈춘다. 그 사이 push가 있으면 옛 커밋에 등록돼 결과 댓글이 '리뷰 없음'으로 읽었다. 저장소 체크아웃은 여전히 이벤트 커밋이다.

## 시험(끝 조건)

워크플로 셸이라 단위 시험 틀이 없다. PR에 견본 실행 기록을 붙인다.

1. 견본 JSON(`claude[bot]` 인계 둘, 사람 `인계:` 하나, 권한자 댓글 하나)에 1, 2, 3의 jq를 그대로 돌린 출력. 마지막 세션 인계만 나오고 사람 `인계:`는 빠짐을 보인다. 시작 시각 뒤 인계가 없으면 0이 나옴을 보인다.
2. 견본 리뷰 목록(옛 sha 리뷰, head sha 리뷰, 사람 리뷰)에 4의 jq를 돌린 출력, 그리고 head 리뷰가 없을 때 `리뷰 없음`.
3. 병합 뒤 실제 실행: 설계 인계가 있는 이슈의 구현 실행 아티팩트나 로그에서 `issue-input.md`의 "마지막 세션 인계 댓글" 절에 그 댓글이 있음을 확인해 결과 절에 링크.

## 하지 않는 것

- 권한, 허용 도구 확대. 새 워크플로 파일.
- design, summary 입력의 인계 조각(summary는 후속 후보).
- 리뷰 턴 상한.
