# 537. 구현 세션이 실패해도 만든 커밋을 브랜치에 올린다

이슈: [#537](https://github.com/woowacourse-teams/2026-to-discount/issues/537)

## 문제

`.github/workflows/wf-implement.yml`의 Claude 단계(`id: claude`, `--max-turns 80`)가 턴 한도로 실패하면 뒤 단계 중 `always()`가 없는 것은 모두 건너뛴다.

- "세션 커밋 보관"(`id: keep`): `if: steps.start.outputs.sha != ''`. 암묵 `success()`가 붙어 건너뜀.
- 두 번째 checkout, "브랜치 push": `if: steps.keep.outputs.branch != ''`. 건너뜀.
- "구현 패치 만들기", "구현 결과 보관": `always()`라 돈다. 커밋은 artifact로만 14일 남는다.
- "실패하면 blocked 라벨과 원인 댓글": 돈다. 다만 커밋 수는 말하지 않는다.

## 범위와 번지는 곳

- `docs/CHANGE-PROPAGATION.md`에는 워크플로 묶음이 없다. 직접 같은 패턴을 찾았다.
- **`wf-reflect.yml`(리뷰 반영)**: "세션 커밋 보관/checkout/브랜치 push" 세 단계가 글자까지 같고 같은 결함이 있다(73행 주석이 2026-10-23 mono #153 커밋 유실을 이미 적고 있다). **이번 작업에 같이 넣는다.** 한쪽만 고치면 반영 세션에서 같은 유실이 남는다.
- `wf-design.yml`: 보관 단계 조건이 `steps.perm.outputs.ok == 'true'`이고 같은 결함이 있으나, push 단계가 PR 생성까지 묶여 있어 "PR을 정상 완료로 만들지 않는다"를 지키려면 단계를 쪼개야 한다. 설계 세션은 커밋이 문서 하나라 잃어도 다시 돌리면 된다. **이번에 넣지 않는다.** 후속 조치로 남긴다.
- 턴 한도 80 변경은 범위 밖(이슈 참고).
- 화면, API 변경 없음.

## 설계

### 1. 조건 바꾸기 (wf-implement.yml, wf-reflect.yml 같게)

| 단계 | 지금 | 바꾼 뒤 |
|---|---|---|
| 세션 커밋 보관 | `steps.start.outputs.sha != ''` | `!cancelled() && steps.start.outputs.sha != ''` |
| 두 번째 checkout | `steps.keep.outputs.branch != ''` | `!cancelled() && steps.keep.outputs.branch != ''` |
| 브랜치 push | `steps.keep.outputs.branch != ''` | `!cancelled() && steps.keep.outputs.branch != ''` |

- `!cancelled()`는 실패 뒤에도 돌고 취소(사람 취소, `timeout-minutes` 초과)에서는 돌지 않는다. 이슈 할 일 1.
  - 시간 초과도 GitHub에서는 cancelled로 잡힌다. 시간 초과 때도 push하지 않는다. 패치 artifact는 그대로 남는다.
- `keep`이 새 커밋 없음으로 `branch`를 비우면 checkout과 push가 건너뛰어 브랜치가 안 바뀐다. 끝 조건 2(커밋 없는 실패에서 브랜치 안 생김)는 이미 이 길로 성립한다. 구현은 설계 브랜치를 늘 이미 있는 것으로 받으므로 "브랜치가 생기지 않음"은 "원격 head가 START 그대로"로 확인한다.
- 앞 단계(예: 설계 브랜치 찾기, App 토큰)가 실패해 `start`가 비었으면 지금처럼 건너뛴다.

### 2. push 전 검사는 같은 단계를 지나므로 그대로 같다 (할 일 4)

- 지금 push 전 검사는 `keep`의 브랜치 이름 검사(`feat/[0-9]*-*`)와 `push` 단계의 구조 문서 재생성뿐이다. 바뀐 파일 범위나 비밀값 검사 단계는 이 워크플로에 없다.
- 실패 길은 새 단계를 만들지 않고 같은 세 단계를 조건만 넓혀 지난다. 따라서 검사가 갈라질 수 없다. 별도 실패용 push 단계를 만들지 않는 이유다.

### 3. 결과물 확인과 ready는 실패 길에서 돌지 않는다 (할 일 2)

- "결과물 확인과 ready"(wf-implement), "결과물 확인"(wf-reflect)의 조건은 손대지 않는다. 암묵 `success()`라 세션이 실패했으면 건너뛴다. draft가 풀리지 않고 제목, 본문도 바뀌지 않는다.
- 실행은 Claude 단계의 실패로 이미 실패다. 따로 `exit 1`을 둘 필요 없다.

### 4. 멈춤 안내 댓글에 커밋 수를 넣는다 (할 일 2)

"세션 커밋 보관"이 커밋 수를 출력한다.

```sh
n=$(git rev-list --count "$START..HEAD")
echo "n=$n" >> "$GITHUB_OUTPUT"
```

"실패하면 blocked 라벨과 원인 댓글" 단계에 env `PUSHED: ${{ steps.keep.outputs.n }}`, `PUSH_OK: ${{ steps.push.outcome }}`(push 단계에 `id: push` 추가), `TURNS`를 넣어 문구를 고른다.

- 세션 실패(`steps.claude.outcome == failure`, env `SESSION`)이고 push 성공(`PUSH_OK == success`)이고 `PUSHED > 0`:
  `구현 세션이 멈췄다(턴 한도 또는 오류). 브랜치 <branch>에 커밋 <N>개를 올렸다. PR은 draft 그대로다. 커밋 안 된 변경은 실행 페이지 Artifacts의 uncommitted.diff에 있다: <RUN_URL> . 이어가려면 blocked 라벨을 떼고 /approve-design 을 다시 단다.`
- 그 밖(커밋 없음, push 실패, 취소, 세션은 성공했는데 결과물 확인이나 ready가 실패): 지금 문구 그대로.
- 턴 한도인지는 "거부된 도구와 턴 수" 단계가 읽는 실행 파일의 `subtype`(`error_max_turns`)으로 가린다. 그 단계에 `id: turns`를 달고 `subtype=`을 출력해 문구의 "(턴 한도 또는 오류)"를 "턴 한도"로 좁힌다. 못 읽으면 넓은 문구를 쓴다. 문구가 아니라 실행 파일의 구조 필드로 판정한다(AGENTS.md 2).
- "실패하면" 단계는 "거부된 도구와 턴 수" 뒤에 있으므로 순서는 그대로 둔다.
- wf-reflect는 같은 내용을 PR 댓글로 남기고 다시 시작 명령을 `/reflect`로 쓴다.

### 5. 커밋 안 된 변경 (할 일 3)

"구현 패치 만들기"의 `uncommitted.diff`가 그대로 맡는다. 바꾸지 않는다.

- 주의: push 단계가 돈 뒤에는 워킹 트리가 두 번째 checkout이다. 세션의 커밋 안 된 변경은 첫 checkout과 함께 사라져 `git diff HEAD`가 비게 된다. 이는 성공 길에서도 지금 그대로인 동작이다. 실패 길에서 diff를 지키려면 "세션 커밋 보관"에서 먼저 `git diff HEAD > "$RUNNER_TEMP/patches/uncommitted.diff"`를 떠 두고, "패치 만들기" 단계는 파일이 이미 있으면 덮지 않는다(`[ -s ... ] ||`). 두 워크플로 모두 같게 한다.

## 확인 (끝 조건)

워크플로라 단위 테스트가 없다. 시험 실행으로 확인한다.

1. 턴 한도를 낮춘 시험: 임시로 `--max-turns`를 작게(예: 15) 둔 브랜치에서 커밋 하나 이상이 나오는 이슈로 `/approve-design`.
   - 원격 설계 브랜치 head가 START와 다르다.
   - 이슈에 "커밋 N개를 올렸다" 댓글과 `blocked` 라벨.
   - PR이 draft 그대로.
   - 실행 결과 failure.
2. 커밋 없는 실패: `--max-turns 2` 같은 값으로 시험. 원격 head가 START 그대로, 이슈에는 지금 문구.
3. 취소: 시험 1 실행을 세션 중에 취소. push 단계가 skipped.
- 시험이 끝나면 `--max-turns`를 80으로 되돌린다. 시험용 값을 main에 남기지 않는다.
- `actionlint`가 있으면 두 파일에 돌린다.

## 후속 조치

- 설계 세션 실패 시 커밋 보존: `wf-design.yml`의 "브랜치 push와 PR"을 push와 PR 생성으로 나누고 push만 `!cancelled()`로 돌린다. 끝 조건은 턴 한도로 실패한 설계 실행에서 브랜치에 커밋이 있고 PR은 안 생김.

## 열린 질문

- 시간 초과(`timeout-minutes: 60`)는 취소로 잡혀 push하지 않는다. 시간 초과도 push해야 하면 조건을 `always()`로 하고 사람 취소를 따로 가려야 하는데, Actions에서 둘을 구분하는 신호가 없다. 지금 설계는 push하지 않는 쪽이다.

## 변경

- 2026-12-24, 리뷰 반영(PR #566): 4절 "멈췄다" 문구 조건에 세션 실패(`steps.claude.outcome == failure`)를 더했다. 처음 표는 push 성공과 커밋 수만 봐서, 세션은 성공해 커밋을 올렸는데 "결과물 확인과 ready"(인계 댓글 없음, PR 없음, `gh pr edit` 실패)나 "결과물 확인"(반영 댓글 없음)이 실패해도 "턴 한도 또는 오류"로 안내했다. 그때는 진짜 원인이 가려지고 "PR은 draft 그대로다"도 틀릴 수 있다. 이제 그 경우는 기존 문구로 로그를 보게 한다. 두 워크플로 모두 같게 고쳤다.
