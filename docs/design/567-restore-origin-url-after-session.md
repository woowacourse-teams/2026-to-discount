# 567. Claude 세션 뒤 origin 주소 되돌리기

이슈: [#567](https://github.com/woowacourse-teams/2026-to-discount/issues/567)

## 문제

- `claude-code-action`은 시작할 때 `origin`을 `https://github.com/<저장소>.git`으로 바꾼다.
- `actions/checkout`은 저장된 주소가 `$GITHUB_SERVER_URL/$GITHUB_REPOSITORY`와 다르면 작업 폴더를 지우고 새로 받는다(로그 `Deleting the contents of`).
- 자체 실행기는 작업 폴더를 작업 사이에 남기므로 세션 다음 작업과 같은 작업 안 두 번째 checkout이 매번 3~5분을 쓴다.

## 바꿀 자리

세션 액션을 부르는 공용 워크플로는 여섯 개다(`grep claude-code-action .github/workflows`로 셈, 2026-12-24).

| 워크플로 | 세션 뒤 checkout | 세션 뒤 push |
|---|---|---|
| `wf-design.yml` | 있음, `steps.keep.outputs.branch != ''`일 때만 | 두 번째 checkout 뒤 "브랜치 push와 PR" |
| `wf-implement.yml` | 있음, `!cancelled() && steps.keep.outputs.branch != ''` | 두 번째 checkout 뒤 "브랜치 push" |
| `wf-reflect.yml` | 있음, 조건은 wf-implement와 같음 | 두 번째 checkout 뒤 "브랜치 push" |
| `wf-review.yml` | 없음 | 없음 |
| `wf-summary.yml` | 없음 | 없음 |
| `wf-followups.yml` | 없음 | 없음 |

이슈는 앞 네 개를 짚었고 "다른 공용 워크플로"로 `wf-summary`, `wf-followups`를 넣는다.

## 결정

1. **되돌리는 단계 하나를 정한다.** 이름은 `origin 주소 되돌리기`, 내용은 한 줄:
   ```yaml
   - name: origin 주소 되돌리기
     if: always()
     run: git remote set-url origin "$GITHUB_SERVER_URL/$GITHUB_REPOSITORY" || true
   ```
   - `|| true`: 세션 전에 checkout이 실패해 `.git`이 없는 경우에도 정리 단계가 실패로 보이지 않기 위함.
   - 토큰 든 주소가 `.git/config`에 남아 있었다면 같이 덮인다.
2. **두 번째 checkout이 있는 세 워크플로(`wf-design`, `wf-implement`, `wf-reflect`)는 두 곳에 둔다.**
   - 두 번째 checkout 바로 앞. 그 checkout이 폴더를 지우지 않게 하기 위함.
   - 잡의 맨 마지막(blocked 댓글 단계 뒤). 두 번째 checkout은 커밋이 있을 때만 돌므로, 커밋이 없거나 앞 단계가 실패, 취소되면 앞의 되돌림만으로는 다음 작업이 다시 받는다. 맨 끝 단계는 `if: always()`라 모든 경우를 덮는다.
   - 두 번째 checkout 앞의 것도 `if: always()`로 둔다. 세션 실패 뒤에도 checkout이 도는 wf-implement, wf-reflect와 맞추기 위함.
3. **나머지 세 워크플로(`wf-review`, `wf-summary`, `wf-followups`)는 잡의 맨 마지막에 하나만 둔다.**
4. **push와의 순서.** 세션 뒤 push는 모두 두 번째 checkout 뒤에 있고, 두 번째 checkout이 주소를 스스로 `$GITHUB_SERVER_URL/$GITHUB_REPOSITORY`로 맞추며 자격은 extraheader로 넣는다. 그래서 되돌림이 push보다 앞서도 push 자격과 주소가 바뀌지 않는다. 할 일 2의 "push 뒤에 둔다"는 맨 끝 단계가 이미 push 뒤라 따로 옮길 것이 없다.
   - 구현자는 각 파일에서 세션 뒤 `git push`가 두 번째 checkout 뒤에만 있는지 다시 확인한다. 세션과 두 번째 checkout 사이에 `origin`을 쓰는 단계(`wf-design` "세션 커밋 보관"의 `git merge-base HEAD origin/main`)는 원격 추적 브랜치만 읽고 주소를 쓰지 않으므로 순서에 영향 없다.
5. **잡이 여럿이면** 세션을 부르는 잡에만 넣는다. 다른 잡은 세션이 주소를 바꾸지 않는다.

## 번지는 범위

- `docs/CHANGE-PROPAGATION.md`에 이 자리 묶음은 없다. 15절(댓글 입력 권한 판정)이 같은 다섯 파일을 가리키지만 바꾸는 단계가 달라 이번 작업에 넣지 않는다.
- 여섯 워크플로가 같은 한 줄을 복사하게 되므로 CHANGE-PROPAGATION에 "세션 뒤 origin 되돌림" 묶음(여섯 파일, 두 번째 checkout 앞과 잡 끝)을 새로 적는다. 문서만 바뀌는 일이라 같은 PR에 넣는다.
- 수집 저장소의 같은 액션 사용처는 이 저장소 밖이라 다루지 않는다. 후속 조치로 남긴다.

## 확인

- 테스트로 박을 자리: 워크플로 YAML 검사 스크립트가 있으면(`scripts/`) "`claude-code-action`을 쓰는 잡은 `set-url origin` 단계를 `if: always()`로 가진다"를 검사에 더한다. 없으면 구현자가 인계 댓글에 그렇다고 적고 아래 실측만 한다.
- 실측(끝 조건): 병합 뒤 자체 실행기에서 리뷰나 설계 세션 다음 작업의 checkout 로그에 `Deleting the contents of`가 없다. 설계 세션 실행 안의 두 번째 checkout 로그에도 없다. 양성 신호로 같은 로그에 `Fetching the repository`가 있고 checkout 시간이 수십 초 안쪽인지 본다(로그를 제대로 봤다는 증거).

## 열린 질문

- 없음. 맨 끝 단계를 하나만 두고 두 번째 checkout 앞의 것을 뺄지는, 그 checkout이 폴더를 지우는 것이 이슈의 측정(303초, 225초) 대상이라 빼지 않는다.

## 변경 이력

- 2026-12-25: 이슈 댓글(nn98, 2026-12-24T15:00:01Z, `/approve-design` 앞)에 따라 `docs/CHANGE-PROPAGATION.md`에 두 건을 더한다. (1) 12절 표의 `steps.<단계>.conn`, `fleet.<시리얼>.conns` 행에 서버 사본에서 무선 주소가 빠진다는 설명(tracker PR #1074). (2) 새 16절 "창 깨우기 결과 줄". 이 설계의 "세션 뒤 origin 되돌림" 묶음은 17절로 들어간다.
