# 541. 옛 커밋이 배포 저장소를 덮지 않게 하고 빠진 검사를 돌린다

이슈: [#541](https://github.com/woowacourse-teams/2026-to-discount/issues/541)

## 한 줄

미러 워크플로를 ref마다 한 줄로 세우고 브랜치 최신을 받게 한다. 리뷰 반영 워크플로에 구조 문서 재생성을 넣는다. `scripts/` 시험 여섯 파일을 CI가 모두 돌린다. `experiments.py top`이 쉼표로 나눈 이벤트를 받는다.

## 변경 전파 점검

- **8번(저장소 경계와 배포 순서)**: 미러가 이 묶음의 "어디로" 칸이다. 미러 대상, 제외 목록(`.git/`, `.github/`), 커밋 문구 형식(`mirror: <저장소>@<SHA>`)은 그대로 둔다. 저쪽 `deploy.yml`과 배포 알림은 커밋 문구의 SHA 자리만 읽을 수 있어 형식을 바꾸지 않는다. SHA 값만 "받은 커밋"으로 바뀐다.
- **9번(새 파일을 더할 때)**: 구조 문서 재생성이 이 묶음이다. `wf-design.yml`, `wf-implement.yml`에 이미 있고 이번에 `wf-reflect.yml`을 채워 셋이 같아진다. 새 파일은 안 만든다.
- **7번(행동 이벤트)**: `experiments.py`는 분석 도구라 이벤트 이름 목록(`ALLOWED_EVENTS`)을 바꾸지 않는다. 묶음 밖이다.
- 나머지 묶음은 닿지 않는다.

## 1. 미러 경합

### 지금

- `concurrency`가 없다. main에 A, B를 연달아 올리면 두 실행이 동시에 돈다.
- `actions/checkout`은 이벤트 SHA를 받는다. B가 먼저 끝나고 A가 늦게 끝나면, A는 B가 민 최신 미러를 clone한 뒤 A의 내용으로 `rsync --delete`를 해 B의 변경을 지운다. push는 fast-forward라 막히지 않는다.
- 실제로 난 기록은 못 찾았다(이슈 배경). 관측이 아니라 구조상 열려 있는 구멍이다.

### 바꿀 것 (`.github/workflows/mirror-deploy-repos.yml`)

1. 워크플로 맨 위에 넣는다.
   ```yaml
   concurrency:
     group: mirror-${{ github.ref }}
     cancel-in-progress: false
   ```
   - ref마다 한 줄. `main`과 `preview/<이름>`은 서로 막지 않는다.
   - 도는 실행은 취소하지 않는다. 반쯤 민 상태로 끊기지 않게 하기 위함이다.
   - GitHub는 대기 실행을 하나만 둔다. 셋째가 오면 둘째 대기가 취소된다. 아래 2번 때문에 남은 대기가 브랜치 최신을 받으므로 잃는 내용이 없다.
   - 매트릭스(web, api) 두 잡은 같은 실행 안이라 서로 막지 않는다.
2. checkout에 `ref: ${{ github.ref }}`를 준다. 이벤트 SHA가 아니라 그 시점 브랜치 머리를 받는다. `workflow_dispatch`도 같은 길이다.
3. 받은 커밋을 적는다. push 단계 앞에서 `SRC=$(git rev-parse HEAD)`를 구해 커밋 문구를 `mirror: ${{ github.repository }}@$SRC`로 쓴다. `github.sha`를 커밋 문구에 쓰지 않는다.
   - 이벤트 SHA와 받은 SHA가 다르면 로그에 한 줄 남긴다(`이벤트 <a>, 받은 커밋 <b>`). 다음 실행이 덮을 몫을 앞 실행이 대신 민 경우라 실패가 아니다.
   - 슬랙 실패 알림의 `GITHUB_SHA::7`은 실행을 일으킨 이벤트 표시라 그대로 둔다.

### 안 하는 것

- push 직전 원격 머리 비교(compare-and-swap)는 넣지 않는다. 같은 ref 실행이 하나뿐이고 미러에 직접 커밋하지 않는 규칙이 있어 원격이 그사이 바뀔 자리가 없다.

## 2. 리뷰 반영의 구조 문서

`wf-reflect.yml`의 "브랜치 push" 단계에서 `git am` 다음, `git push` 앞에 `wf-design.yml` 202~204행과 같은 세 줄을 넣는다(`scripts/generate_project_structure.py`가 있을 때만 돌리고, `docs/PROJECT-STRUCTURE.md`가 바뀌었을 때만 `docs: 구조 문서 재생성`으로 커밋).

- 이 잡은 python 역할일 때만 `setup-python`을 하지만, 생성기는 표준 라이브러리만 쓰고 러너 기본 `python3`로 `wf-design.yml`에서 돈다. 같은 조건이다.
- 리뷰 반영 세션이 파일을 더해도 구조 검사가 브랜치에서 빨개지지 않는다.

## 3. 실패 시험과 CI

### 원인

`scripts/test_active_users.py::test_every_exclusion_reason_drops_the_visitor`의 `resize` 방문자가 `None`으로 나온다.

- `Visitor.looks_developer`(`scripts/experiments.py` 104행)는 #511부터 전체 기간 `widths`가 아니라 세션별 `sess_widths`를 본다. 모니터 두 대, 다른 날, 폰 회전을 사람으로 세기 위함이다.
- 시험 픽스처 `FakeVisitor`는 `widths`만 채운다. `sess_widths`가 비어 창 조절 판정이 서지 않는다.
- 판정 코드가 맞고 픽스처가 낡았다. 판정을 `widths`로 되돌리지 않는다(#511 회귀가 다시 열린다).

### 고칠 것

- `FakeVisitor`가 `widths`를 받으면 한 세션(`"s"`)의 `sess_widths`에도 같은 폭을 넣는다. `devices`는 비워 둔다(모바일이면 판정이 빠진다).
- 같은 파일에 한 줄 더: 폭 800과 1440을 **서로 다른 세션**에서 본 방문자는 `ex.excluded`가 `None`이다. #511의 뜻을 이 파일에서도 박는다.

### CI (`.github/workflows/check-project-structure.yml`)

- `python3 -m pytest scripts/test_generate_project_structure.py -q`를 `python3 -m pytest scripts -q`로 바꾼다.
- 시험이 `requirements.txt`의 패키지를 읽으면 `pip install -r requirements.txt pytest`로 바꾼다. 구현자가 여섯 파일의 import를 보고 정한다.
- **양성 신호**: CI 로그의 수집 건수가 `scripts/test_*.py` 여섯 파일의 시험 합(이슈 기준 38 + `test_generate_project_structure.py` 몫 + 이번에 더한 것)과 맞는지 PR에 적는다. "통과"만 보고 몇 개가 돌았는지 모르면 안 된다.
- `experiments.py --selftest`도 같은 잡에서 한 줄로 돌린다. 지금은 아무 CI도 안 돌린다.

## 4. `experiments.py top`의 여러 이벤트

### 지금

`--event` 기본값이 `GOAL`(`"offer_link_click,banner_click"`)인데 `cmd_top`은 `ev != args.event`로 비교한다. 쉼표가 든 이름과 같은 이벤트는 없어 표가 늘 빈다. 빈 표와 "도달 0"이 구분되지 않는다.

### 바꿀 것

- `goals`와 같은 쪼개기로 이벤트 집합을 만든다. 함수 하나(`_split(text)`)로 뽑아 `goals`와 `cmd_top`이 함께 쓴다.
- 여럿이면 합집합이다. 한 사람이 두 이벤트에서 같은 값을 냈으면 한 번 센다(지금 `seen[val]`이 집합이라 그대로 된다).
- 머리줄은 `offer_link_click,banner_click의 brand별 도달 인원`처럼 받은 이벤트를 그대로 적는다.
- 표가 비면 `해당 이벤트에 <prop> 값이 있는 사람이 없다`를 한 줄 찍는다. 빈 출력으로 끝내지 않는다.

### 자체 점검

`selftest`에 한 줄: 두 이벤트(`offer_link_click`, `banner_click`)를 각각 다른 사람이 낸 행으로 `cmd_top`이 두 값 모두를 센다. 출력은 `contextlib.redirect_stdout`으로 받는다. 시험 파일 `test_experiments.py`에도 같은 검사를 하나 둔다(CI가 그쪽을 돌린다).

## 끝 조건

- CI가 `scripts` 시험을 모두 돌려 통과하고, 로그의 수집 건수가 위 합과 같다.
- 미러 커밋 문구의 SHA가 그 실행이 받은 커밋(그 시점 브랜치 최신)과 같다. 연달아 두 번 push했을 때 두 실행이 겹치지 않고 차례로 돈다(Actions 실행 기록).

## 확인 방법

- `python3 -m pytest scripts -q`, `python3 scripts/experiments.py --selftest`.
- 미러는 병합 뒤 main에 문서만 두 번 연달아 올려 실행 기록에서 둘째가 "대기"였다가 첫째 뒤에 도는지, 미러 로그의 SHA를 본다. 문서만 바꾸면 `web/`, `api/`가 안 바뀌어 "바뀐 것이 없다"로 끝나니 순서만 보는 확인이다.

## 하지 않는 것

- 미러 대상, 제외 목록, 미러 쪽 `deploy.yml`.
- `active_users`의 판정 규칙, `ALLOWED_EVENTS`.
