# 562. 반영 세션이 권한자의 PR 댓글과 리뷰 본문을 읽게 한다

이슈: https://github.com/woowacourse-teams/2026-to-discount/issues/562

## 문제

- `wf-reflect.yml` "지적 입력 준비"(157~182행)는 PR 댓글을 `author_association`이 OWNER, MEMBER, COLLABORATOR인 것만 넘긴다(173행).
- 리뷰 스레드도 `authorAssociation`으로 거른다(169행).
- 같은 파일의 "댓글 작성자 권한 확인"(61행)은 `collaborators/<이름>/permission`으로 판정해 `/reflect`를 통과시켰다. 그래서 실행은 시작되는데 지적은 빠진다. 두 판정이 서로 다른 기준을 쓰는 것이 원인이다.
- 리뷰 본문(`pulls/<번호>/reviews`의 `body`)은 아예 읽지 않는다.

`author_association`이 워크플로 토큰에서 어떤 값으로 나오는지는 **확인하지 않았다**(추정: 조직 구성원 비공개면 CONTRIBUTOR나 NONE). 구현 때 실행 로그에 값을 한 번 찍어 확인한다(할 일 1). 값이 무엇이든 아래 설계는 같다. 판정을 permission으로 바꾸면 그 값에 기대지 않는다.

## 결정

1. **권한 판정을 permission 하나로 모은다.** 입력에 넣을 작성자를 `collaborators/<이름>/permission`이 `admin` 또는 `write`인 사람과 정해진 봇으로 정한다. `author_association`은 쓰지 않는다.
   - 작성자 수만큼 API를 부르지 않도록, 댓글, 리뷰, 스레드 작성자 이름을 모아 중복을 뺀 뒤 한 번씩만 묻고 허용 목록(JSON 배열)을 만든다. jq에 `--argjson ok`로 넘겨 `.user.login | IN($ok[])`로 거른다.
   - permission 조회가 실패(404, 외부인)하면 허용하지 않는다. 지금처럼 권한 없는 사람은 빠진다.
   - 봇 허용 목록은 지금 그대로다: `coderabbitai[bot]`, 스레드의 `coderabbitai`, `github-actions`.
2. **리뷰 본문을 입력에 넣는다.** `## 리뷰 본문` 절을 PR 댓글 절 뒤에 둔다.
   - `gh api repos/$GH_REPO/pulls/$PR/reviews --paginate`에서 `body`가 빈 것을 빼고, 작성자를 1번과 같은 허용 목록으로 거른다. 자동 리뷰(`claude[bot]`, `github-actions[bot]`)도 허용 목록에 넣는다.
   - 형식: `### <login> (<state>)\n<body>\n`.
3. **같은 필터를 쓰는 다른 워크플로도 이번에 맞춘다.** `wf-design.yml`(102행), `wf-implement.yml`(182행), `wf-review.yml`(79행), `wf-summary.yml`(81행)이 이슈 댓글을 같은 `author_association` 조건으로 거른다. 같은 원인으로 권한자의 댓글이 설계, 구현, 리뷰, 요약 세션에서도 빠질 수 있다. 판정 방식만 1번과 같게 바꾸고, 절 제목의 "(OWNER, MEMBER, COLLABORATOR만)"은 "(쓰기 권한자만)"으로 고친다.
   - 허용 목록을 만드는 셸 조각은 워크플로마다 복사한다. 공용 스크립트로 빼는 것은 이번 범위가 아니다(아래 "하지 않는 것").
4. **tracker 대응.** 이슈 할 일 4(tracker에 같은 절이 있으면 맞춤)는 이 저장소에서 할 수 없다. tracker는 비공개라 이 세션이 읽지 못했다. 후속 이슈로 넘긴다.

## 변경 묶음 (CHANGE-PROPAGATION)

`docs/CHANGE-PROPAGATION.md`에 워크플로 댓글 필터 묶음은 없다. 대신 같은 조건 문자열을 grep으로 찾아 위 다섯 파일을 한 묶음으로 본다. 한 곳만 고치면 반영은 되고 설계, 구현 세션에서 같은 지적이 다시 빠진다. 묶음을 CHANGE-PROPAGATION에 한 줄 더한다(문서 변경, 구현 PR에 포함).

## 구현 범위

- 고칠 파일: `.github/workflows/wf-reflect.yml`, `wf-design.yml`, `wf-implement.yml`, `wf-review.yml`, `wf-summary.yml`, `docs/CHANGE-PROPAGATION.md`.
- 할 일 1의 확인: `wf-reflect.yml` 지적 입력 준비에서 PR 댓글의 `.user.login`과 `.author_association`을 로그에 한 번 찍는다. 확인이 끝나면 지운다(구현 PR 안에서).

## 검증

- Given 줄 댓글 없이 쓰기 권한자가 `/reflect` 댓글에만 지적을 적은 PR / When 반영 실행 / Then `findings.md`의 "PR 댓글" 절에 그 댓글이 들어감(시험 실행 로그).
- Given 권한 없는 계정의 PR 댓글 / When 반영 실행 / Then 입력에 들어가지 않음(시험 실행 로그).
- Given 본문만 있는 리뷰(`state: COMMENTED`, 줄 댓글 없음) / When 반영 실행 / Then "리뷰 본문" 절에 들어감(시험 실행 로그).
- 워크플로라 단위 테스트 틀이 없다. 허용 목록을 거르는 jq 식은 고정 JSON 조각에 `jq`를 돌려 결과를 PR 본문에 붙인다.

## 하지 않는 것

- 허용 목록 셸 조각을 공용 스크립트나 composite action으로 빼기. 다섯 곳이 같은 일을 하지만 지금은 판정 기준만 맞춘다.
- 반영 횟수 제한(2회) 바꾸기.

## 후속

- tracker 반영 입력 권한 판정 맞추기: tracker 워크플로와 `scripts/local_implement.py`에 `author_association`으로 댓글을 거르는 곳이 있으면 permission 판정으로 바꾼다. 끝 조건은 같은 grep이 0건이고 쓰기 권한자 댓글이 입력에 들어가는 것.
