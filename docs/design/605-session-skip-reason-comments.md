# 605. 세션 워크플로가 커밋 없이 끝난 까닭과 건너뛴 까닭을 댓글로 남긴다

이슈: https://github.com/woowacourse-teams/2026-to-discount/issues/605
출처: nn98/delivery-discount-tracker#1201 (항목 1~3), 세션 2026-12-30-workflow-comments.

## 문제

1. `wf-implement.yml`, `wf-reflect.yml`의 "실패하면 blocked 라벨과 원인 댓글"은 "세션이 실패했다. 로그: …"만 적는다. 세션이 파일을 고치고 커밋하지 않았는지, 도구가 거절됐는지는 댓글에 없다.
   - "거부된 도구와 턴 수"(`id: turns`)가 `permission_denials`를 이미 읽지만 로그에만 찍는다(`jq -c … || true`).
   - 커밋 안 된 변경은 "세션 커밋 보관"(`id: keep`)이 `uncommitted.diff`로 떠 두지만 줄 수, 파일 수를 출력으로 내지 않는다.
2. `wf-implement.yml` "역할 고르기"는 영역 라벨이 없으면 댓글을 달고 `exit 0`으로 끝난다. 뒤 단계가 모두 `agent != ''` 조건이라 건너뛰고 잡은 초록이다. 실행 목록에서는 구현이 돈 것처럼 보인다.
3. `wf-result-comment.yml` 52~57행은 `gh api … 2>/dev/null || true`. `gh api`는 404일 때 응답 본문(`{"message":"Not Found",…}`)을 표준 출력에 쓰고 0이 아닌 값으로 끝난다. `|| true`가 종료 코드만 지우고 출력은 `shot`, `dep`에 남아 `360px 스크린샷(아티팩트): {"message":"Not Found"…` 줄이 찍힌다. `ios-shot.yml`이 없는 tracker에서 매번 난다.

## 바꿀 것

### A. 실패 댓글에 커밋 안 된 파일 수 (`wf-implement.yml`, `wf-reflect.yml`)

- "세션 커밋 보관"(`keep`)에서 `git diff HEAD`를 뜨는 줄 바로 뒤에 센다. 두 번째 checkout 전이라 세션의 워킹 트리 그대로다.
  - `d=$(git status --porcelain | wc -l | tr -d ' ')`, `echo "dirty=$d" >> "$GITHUB_OUTPUT"`.
  - `.git/info/exclude`에 `mono/`, `beggars-ops/`가 있어 읽기용 체크아웃은 세지 않는다.
- `keep`는 새 커밋이 없으면 `exit 0`하므로 그 앞에서 출력해야 한다. 순서: diff 뜨기 → `dirty` → `n` → 새 커밋 판정.
- `keep`이 돌지 않은 경우(세션 전 실패, 취소)는 `dirty`가 비고 댓글에 "커밋 안 된 파일: 모름"으로 적는다. 0으로 적지 않는다(미관측과 0을 구분).

### B. 실패 댓글에 거절된 도구와 대상 파일 이름 (`wf-implement.yml`, `wf-reflect.yml`)

- "거부된 도구와 턴 수"(`turns`)가 지금 로그용 `jq -c`는 그대로 두고, 요약 한 줄을 출력으로 더 낸다.
  - 도구별로 `tool_name`과 대상의 basename만: `file_path`가 있으면 `basename`, `command`만 있으면 도구 이름만(`Bash`). 명령 전문과 전체 경로는 넣지 않는다.
  - 모양: `Edit(Header.tsx), Write(Header.test.tsx), Bash` — 중복 제거, 최대 10개, 넘으면 `외 N건`.
  - jq 예: `[.[] | select(.type=="result") | .permission_denials[]? | .tool_name + (if .tool_input.file_path then "(" + (.tool_input.file_path | split("/") | last) + ")" else "" end)] | unique | …`.
  - 개행이 들어가면 `GITHUB_OUTPUT`이 깨지므로 한 줄로 `join(", ")`.
  - `execution_file`을 못 읽으면 비운다. 거절 0건과 구분하기 위해 읽은 경우에만 `read=1`을 같이 낸다. "읽었다"는 jq 종료 코드가 아니라 `permission_denials` 배열을 가진 result 항목이 하나 이상 있다는 뜻이다(PR #606 리뷰).
- "실패하면 blocked 라벨과 원인 댓글"에 env `DIRTY: steps.keep.outputs.dirty`, `DENIED: steps.turns.outputs.denied`, `DENIED_READ: steps.turns.outputs.read`를 넘긴다.
- 두 댓글 문구(멈췄다, 실패했다) 뒤에 공통 꼬리를 붙인다. 댓글은 `--body` 대신 `$RUNNER_TEMP/fail.md`를 만들어 `--body-file`로 넘긴다(파일 이름에 따옴표 등이 있어도 안전).
  - `커밋 안 된 파일: ${DIRTY:-모름}개`(모름이면 `개` 없이)
  - `거절된 도구: $DENIED` / 읽었고 비면 `없음` / 못 읽었으면 `모름`
  - 턴 결과 `subtype`도 이미 있으니 `세션 결과: $SUBTYPE`(비면 생략).

### C. Bash 배경 실행 끄기

- 설계자는 공식 문서를 열 수 없는 세션이라 확인하지 못했다. 구현자가 Claude Code 공식 문서(settings, 환경 변수 목록)에서 확인한다.
  - 후보: 환경 변수 `CLAUDE_CODE_DISABLE_BACKGROUND_TASKS` 같은 설정. **존재를 확인하지 않았다.**
  - 있으면: 두 워크플로의 세션 단계(`id: claude`) `env:`에 넣고, 주석에 문서 주소와 확인 날짜를 적는다.
  - 없으면: 워크플로는 고치지 않고 이슈 #605에 "확인한 문서 주소, 찾은 것 없음"을 댓글로 남긴다.
- 문서에 없는 값을 추측으로 넣지 않는다. 아무 효과 없이 "넣었다"가 되는 것이 가장 나쁘다.

### D. 영역 라벨 없이 건너뛴 구현을 실패로 (`wf-implement.yml`만)

- "역할 고르기"의 마지막 `else`(영역 라벨도 collect도 없음)는 지금처럼 이슈 댓글을 단 뒤 `echo "::error::영역 라벨 없음"`, `exit 1`.
  - 잡이 빨갛게 끝나 실행 목록에서 구현이 안 돈 것이 보인다.
  - blocked 단계는 `agent != ''` 조건이라 돌지 않는다. 라벨을 달고 `/approve-design`을 다시 다는 것으로 충분하므로 blocked를 붙이지 않는다(지금 댓글 문구가 이미 그 안내다).
- collect 분기는 정상 경로(로컬 러너 몫)라 `exit 0` 그대로.
- 지금 코드가 이미 그 댓글을 단다. 이슈 배경의 "댓글이 없었다"가 다른 경로(권한 미달 `perm`, `local` 라벨)였을 수 있다. 구현자는 그 실행을 찾지 않아도 되고, 확인 4로 댓글이 실제로 달리는지 관측한다.
- `wf-reflect.yml`의 같은 분기는 이슈 범위 밖이라 그대로 둔다(PR 댓글은 이미 남는다). 리뷰 포인트로 묻는다.

### E. 결과 댓글의 프리뷰, 스크린샷 줄 (`wf-result-comment.yml`)

- 52~57행을 종료 코드로 거른다. 실패하면 값을 버린다.
  - `dep=$(gh api … 2>/dev/null) || dep=""`
  - `prev`, `shot`도 같은 모양.
- 값이 주소일 때만 적는다: `case "$prev" in https://*) echo; echo "프리뷰: $prev";; esac`, `shot`도 같다.
  - 구조로 거른다: 오류 본문의 문구(`Not Found`)를 찾지 않는다.

## 번지는 범위 (CHANGE-PROPAGATION)

- 15절(댓글 입력 권한 판정): "입력 준비" 단계를 건드리지 않는다. 고칠 것 없음.
- 17절(origin 주소 되돌리기): 단계 이름, 개수 그대로. `grep -c "origin 주소 되돌리기"`가 implement, reflect 2로 유지.
- 18절(실패한 세션의 커밋 push): `keep`의 `if`(`!cancelled() …`)를 바꾸지 않는다. 출력만 더한다.
- A, B는 implement와 reflect가 같은 단계를 복사해 쓰는 새 묶음이다. 둘 중 하나만 고치면 한쪽 댓글에서만 까닭이 빠진다. 이번에 둘 다 고치고, `docs/CHANGE-PROPAGATION.md`에 "20. 세션 실패 댓글의 까닭 줄" 절을 함께 넣는다.
  - 자리: `wf-implement.yml`, `wf-reflect.yml`의 `keep`(dirty), `turns`(denied, read), "실패하면 blocked 라벨과 원인 댓글".
  - 막는 것: 없다. 확인은 `grep -c 'DENIED' .github/workflows/wf-implement.yml .github/workflows/wf-reflect.yml`이 같은 값.
- 세 파일은 tracker도 `workflow_call`로 부른다. 입력(`inputs`, `secrets`)은 바꾸지 않으므로 부르는 쪽(`implement-session.yml`, `reflect-session.yml`, `result-comment.yml`과 tracker의 같은 파일)은 고칠 것 없음.

## 확인

워크플로에는 자동 시험이 없다.

1. 문법: `actionlint` 세 파일 통과(가능하면). 없으면 `python3 -c "import yaml,sys; yaml.safe_load(open(sys.argv[1]))"`로 파싱만.
2. 요약 jq(B): 거절이 있는 `execution_file` 모양의 작은 JSON을 손으로 만들어 jq를 돌린 출력을 PR에 적는다. 전체 경로, 명령 문자열이 안 나오는 것과 0건이면 빈 값인 것.
3. 결과 댓글(E): `gh api repos/<저장소>/actions/workflows/없는파일.yml/runs` 로 404를 내고 수정한 줄이 빈 값을 내는 것을 로컬에서 본다. 병합 뒤 tracker PR 결과 댓글에 스크린샷 줄이 없고(끝 조건 3), mono PR에는 프리뷰 줄이 그대로 있다(양성 신호: 사라져야 할 곳만 사라짐).
4. 라벨 없는 구현(D): 병합 뒤 영역 라벨 없는 시험 이슈에 `/approve-design`. 이슈에 까닭 댓글이 달리고 실행이 `failure`(끝 조건 2).
5. 실패 댓글(A, B): 병합 뒤 처음 실패한 세션의 댓글에 `커밋 안 된 파일:`, `거절된 도구:` 줄이 있다(끝 조건 1). 줄 자체가 있어야 "없음"을 관측한 것이다.

## 하지 않는 것

- 실패 댓글에 명령 전문, 전체 경로, 오류 본문을 넣지 않는다(mono는 공개 저장소).
- `wf-design.yml`의 실패 댓글은 이슈 범위 밖이라 고치지 않는다.
- 거절을 줄이는 허용 목록 변경은 하지 않는다.
