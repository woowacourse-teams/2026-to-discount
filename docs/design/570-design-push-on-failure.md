# 570. 설계 세션이 실패해도 만든 커밋을 브랜치에 올린다

이슈: https://github.com/woowacourse-teams/2026-to-discount/issues/570
출처: #566 (구현, 반영 워크플로의 같은 수정), 관련 #537. #567(origin 주소 되돌리기) 병합 뒤 작업.

## 문제

`.github/workflows/wf-design.yml`에서 설계 세션(`id: claude`)이 턴 한도(`--max-turns 80`)로 실패하면, 뒤 단계 중 기본 조건(`success()`)인 것이 모두 건너뛰어진다.

- "세션 커밋 보관"(`id: keep`, `if: steps.perm.outputs.ok == 'true'`) 건너뜀 → 패치 없음.
- 두 번째 checkout(`if: steps.keep.outputs.branch != ''`) 건너뜀.
- "브랜치 push와 PR" 건너뜀 → 세션 커밋은 artifact(`design-<이슈>-<실행>`, 14일)의 설계 문서로만 남음.

구현(`wf-implement.yml`)과 반영(`wf-reflect.yml`)은 #566에서 `!cancelled()`로 고쳤고, 설계만 남았다.

## 바꿀 것 (`wf-design.yml`만)

| 단계 | 지금 조건 | 바꿀 조건 |
| --- | --- | --- |
| 세션 커밋 보관 (`keep`) | `steps.perm.outputs.ok == 'true'` | `!cancelled() && steps.perm.outputs.ok == 'true'` |
| 두 번째 checkout | `steps.keep.outputs.branch != ''` | `!cancelled() && steps.keep.outputs.branch != ''` |
| 브랜치 push (새, `id: push`) | — | `!cancelled() && steps.keep.outputs.branch != ''` |
| 초안 PR 만들기 (새) | — | `steps.keep.outputs.branch != ''` (기본 `success()` 유지) |

- 지금의 "브랜치 push와 PR" 단계를 둘로 나눈다.
  - **브랜치 push**: 지금 스크립트의 208~214행(원격 브랜치 switch, `git am`, 구조 문서 재생성 커밋, `git push -u`). 내용 그대로.
  - **초안 PR 만들기**: 215~219행(열린 PR 확인, 제목과 본문 준비, `gh pr create --draft`). 내용 그대로. `GH_TOKEN`은 App 토큰 그대로, `B`도 같이 넘긴다.
- 조건 문자열은 `!`로 시작하므로 YAML에서 따옴표로 감싼다(`if: "!cancelled() && ..."`). `wf-implement.yml` 257, 274, 282행과 같은 모양.
- "세션 커밋 보관"의 검사(브랜치 이름 `^feat/<이슈>-[a-z0-9-]+$`, 다시 설계일 때 브랜치 유지, 새 커밋 0개면 실패)는 그대로 둔다. 실패한 실행에서도 같은 검사를 거친다.
  - 세션이 브랜치를 만들기 전에 실패하면 이름 검사에서 `exit 1`. 잡은 이미 실패라 결과가 달라지지 않고, push도 안 한다.
- 단계 앞에 주석 한 줄: `# 세션이 실패(턴 한도 등)해도 커밋이 있으면 올린다(#570, #537). 취소(사람 취소, 시간 초과)는 올리지 않는다. PR은 성공한 실행에서만.`
- 건드리지 않는 단계: "설계 문서 보관"(`always()`), "origin 주소 되돌리기" 두 곳(`always()`), "결과물 확인"(기본 조건이라 실패한 실행에서는 건너뜀), "거부된 도구와 턴 수", "실패하면 blocked 라벨과 원인 댓글"(`failure() || cancelled()`).

## 동작 정리

| 실행 | push | PR | 잡 결과 | blocked |
| --- | --- | --- | --- | --- |
| 세션 성공 | 함 | 만듦(이미 있으면 건너뜀) | 결과물 확인에 따름 | 실패면 붙음 |
| 세션 실패(턴 한도), 커밋 있음 | 함 | 안 만듦 | 실패 | 붙음 |
| 세션 실패, 커밋 없음 또는 브랜치 이름 틀림 | 안 함 | 안 만듦 | 실패 | 붙음 |
| 취소, 잡 시간 초과(`timeout-minutes: 30`) | 안 함 | 안 만듦 | 취소 | 붙음 |

- `!cancelled()`는 실패를 덮지 않는다. 세션 단계가 실패로 남아 잡도 실패이고, `failure()` 조건의 blocked 단계가 돈다.
- 다시 설계(`steps.prev.outputs.branch`가 있음)인 실행이 실패하면, 기존 브랜치에 이번 커밋이 올라가고 기존 초안 PR에 그대로 보인다. 새 PR은 없다. 사람이 blocked를 보고 판단하므로 받아들인다.
- 실패한 실행이 push한 브랜치는 다음 ready 때 "기존 설계 브랜치 확인"이 찾아 그 위에서 이어 쓴다. 다음 성공 실행의 "초안 PR 만들기"가 그때 PR을 연다.

## 번지는 범위 (CHANGE-PROPAGATION)

- 17절(세션 뒤 origin 주소 되돌림): 단계 이름과 개수가 그대로라 `grep -c "origin 주소 되돌리기" .github/workflows/wf-design.yml`은 2로 유지. 고칠 것 없음.
- 15절(댓글 입력 권한 판정): "입력 준비" 단계를 건드리지 않음. 고칠 것 없음.
- "실패한 세션의 커밋 push"는 지금 묶음 목록에 없다. 이번 변경으로 design, implement, reflect 세 파일이 같은 조건 모양(`!cancelled()`를 커밋 보관, 두 번째 checkout, push에)을 갖게 되므로 `docs/CHANGE-PROPAGATION.md`에 새 절을 이번 작업에 함께 넣는다.
  - 자리: `.github/workflows/wf-design.yml`, `wf-implement.yml`, `wf-reflect.yml`의 "세션 커밋 보관", 두 번째 checkout, push 단계.
  - 묶인 이유: 세 단계 중 하나라도 `!cancelled()`가 빠지면 뒤가 건너뛰어져 커밋이 artifact로만 남는다.
  - 막는 것: 없다. 확인은 아래 grep.
- tracker도 같은 `wf-design.yml`을 `workflow_call`로 부르므로 tracker 설계 실행에도 같이 적용된다. tracker 쪽 파일 변경은 없다.

## 확인

워크플로에는 자동 시험이 없다. 다음으로 확인한다.

1. 구조: `grep -n 'cancelled()' .github/workflows/wf-design.yml`에서 keep, 두 번째 checkout, push 세 단계가 `!cancelled()`, blocked 단계가 `failure() || cancelled()`. "초안 PR 만들기"에는 `cancelled()`가 없다.
2. 문법: `actionlint .github/workflows/wf-design.yml` 통과(가능하면).
3. 실패 실행(끝 조건 1, 2): 병합 뒤 시험 이슈에서 `--max-turns`를 낮춘 실행(예: 임시 브랜치에서 3으로 바꿔 `workflow_dispatch`가 없으므로 ready 라벨로 돌림)이나 실제 턴 한도 실패 하나를 관측한다.
   - 양성 신호: 실행 로그의 "브랜치 push" 단계가 `success`이고 `git ls-remote --heads origin "feat/<이슈>-*"`에 브랜치가 있다.
   - PR 없음: "초안 PR 만들기" 단계가 `skipped`(건너뛰었다는 표시가 있어야 '안 만들었다'를 관측한 것). `gh pr list --head <브랜치>`가 비어 있다.
   - 잡 결과 `failure`, 이슈에 `blocked` 라벨과 원인 댓글.
4. 성공 실행(끝 조건 3): 다음 일반 설계 실행에서 "브랜치 push"와 "초안 PR 만들기"가 둘 다 `success`, 초안 PR이 열린다.

## 하지 않는 것

- PR 생성을 실패한 실행에서 하지 않는다(이슈 할 일).
- 취소, 시간 초과에서 push하지 않는다(#566과 같은 정책).
- 커밋 안 된 변경(`git diff HEAD`) 보관은 `wf-implement.yml`에만 있다. 설계 문서는 artifact("설계 문서 보관", `always()`)로 이미 남으므로 더하지 않는다.
