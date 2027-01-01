# 615. 속도 검사에서 브라우저가 늦게 뜨면 한 번 다시 띄운다

이슈: [#615](https://github.com/woowacourse-teams/2026-to-discount/issues/615)

## 문제

`web-perf`(main 배포 뒤와 매일 도는 속도 검사) 실패 4건(실행 49952444428, 50697978476, 52439869926, 52787698184)은 화면 속도 때문이 아니다. `web/scripts/dev/load-tbt.mjs`의 `measure()`가 띄운 브라우저가 15초(300ms × 50회) 안에 디버그 포트를 열지 않았다.

지금 코드(`load-tbt.mjs:28-35`)의 흐름:

1. `/json`을 50번 부른다. 실패는 `catch`로 삼킨다. 포트가 안 열린 것과 탭이 아직 없는 것이 구별되지 않는다.
2. 탭이 없으면 `/json/new`를 부른다(2026-11-19 대비 코드). 포트가 안 열렸으면 이 호출도 `ECONNREFUSED`로 던진다.
3. 던진 예외는 스크립트 전체를 끝낸다. 로그에는 `fetch failed`만 남아 속도 초과와 구별하기 어렵다.

## 결정

### 1. 브라우저 띄우기를 `launch()` 하나로 떼고, 포트가 열렸다는 양성 신호를 본다

`measure()` 앞부분(spawn부터 page 얻기까지)을 `launchPage(port, deps)`로 뗀다. 반환은 `{ page, proc }` 또는 실패 사유.

- **포트 열림의 양성 신호:** `/json/version`이 HTTP 응답을 돌려준 적이 있다. 응답 한 번이라도 받으면 "포트 열림"으로 친다.
- 15초 안에 포트가 열리지 않으면 `{ reason: 'port' }`.
- 포트는 열렸는데 page 탭이 없으면 지금처럼 `/json/new`로 연다. 이 경로는 바꾸지 않는다.

### 2. 포트가 안 열렸을 때만 한 번 다시 띄운다

`measure()`는:

1. `launchPage(port)` 시도.
2. `reason: 'port'`면 첫 프로세스를 `kill()`하고, **다른 포트와 다른 user-data-dir**(`port + 1000`)로 한 번 더 띄운다. 같은 포트는 첫 프로세스가 늦게 잡을 수 있어 쓰지 않는다.
3. 두 번째도 `reason: 'port'`면 `BrowserStartError`를 던진다.
4. 재시도는 회차마다 최대 한 번. 다시 띄운 회차는 stderr에 `브라우저 다시 띄움(포트 <n>)` 한 줄.

재시도하지 않는 것: 포트가 열린 뒤의 실패(WebSocket, `Runtime.evaluate`). 이슈 범위 밖이고, 그쪽 실패는 페이지 문제일 수 있어 가리면 안 된다.

### 3. 두 번 다 안 뜨면 속도 초과와 다른 문구, 다른 종료 코드

- 문구: `실패: 브라우저가 안 떴다(포트 <a>, <b>에서 15초씩). 속도 측정 아님`
- 종료 코드 **3**. 속도 기준 초과는 지금처럼 1, 인자 오류는 2. 워크플로는 0이 아니면 실패라 Slack 알림은 그대로 간다. 로그와 코드로 구별한다.
- 최상위에서 `BrowserStartError`만 잡아 위 문구로 끝낸다. 다른 예외는 지금처럼 그대로 던진다.

### 4. 바꾸지 않는 것

- 속도 기준값(`--max-tbt 1000`, `--max-cls 0.1`, 예외 0)과 `web-perf.yml`의 인자.
- 재는 방법: CPU 감속, 360px, 대기 시간, PerformanceObserver 스크립트, 회차 수와 중앙값 계산.
- 회차가 다시 띄운 브라우저로 쟀더라도 결과는 같은 회차로 친다(회차를 늘리거나 빼지 않음).

## 테스트

`web/scripts/dev/load-tbt.test.mjs`(node:test). `launchPage`와 재시도 함수가 `spawn`, `fetch`, `sleep`을 인자로 받게 해 가짜로 흉내 낸다. 실제 브라우저는 띄우지 않는다.

1. 첫 spawn의 포트는 `fetch`가 늘 `ECONNREFUSED`, 두 번째 포트는 page 탭을 돌려준다 → page를 얻고, 첫 프로세스 `kill()`이 불렸고, spawn이 정확히 2번.
2. 두 포트 모두 `ECONNREFUSED` → `BrowserStartError`, spawn 2번, 두 프로세스 모두 `kill()`.
3. 포트는 열렸고 page 탭이 없음 → 재시도 없이 `/json/new` 호출(기존 대비 코드 보존), spawn 1번.
4. 첫 번째에 바로 뜸 → spawn 1번(재시도가 정상 경로를 바꾸지 않음).
5. 최상위 처리: `BrowserStartError`면 종료 코드 3과 위 문구, 기준 초과면 1. 판정 함수를 떼어 순수 함수로 잰다.

`sleep`을 가짜로 넣어 테스트가 15초를 기다리지 않게 한다.

`load-tbt.mjs`는 import만으로 측정이 돌면 안 된다. 실행부를 `if (import.meta.url === pathToFileURL(process.argv[1]).href)` 안으로 옮긴다. 워크플로가 `node web/scripts/dev/load-tbt.mjs ...`로 부르는 방식은 그대로다.

### 테스트가 실제로 도는지

`web/scripts/run-node-tests.mjs`는 `src/` 아래 `*.test.js`만 돈다. 새 테스트는 거기 잡히지 않는다. `web/package.json`에 `"test:load-tbt": "node --test scripts/dev/load-tbt.test.mjs"`를 두고 `test` 스크립트에 이어 붙인다. 구현 PR에서 `npm test` 출력에 이 파일의 테스트 수(5 이상)가 찍힌 것을 양성 신호로 적는다.

## 번지는 범위

`docs/CHANGE-PROPAGATION.md`에 `load-tbt.mjs`나 `web-perf`가 든 묶음은 없다. 같이 볼 곳:

- `web-perf.yml`: `sparse-checkout: web/scripts/dev`라 새 파일이 같은 폴더면 따로 바꿀 것 없음. 테스트 파일은 의존성 없이 node 내장만 쓴다(워크플로는 `npm install`을 하지 않음).
- `web/scripts/dev/README.md`: 종료 코드 3과 재시도 한 줄 추가.
- `load-tbt.mjs` 위 주석: 2026-11-19 대비 코드 주석 옆에 이번 실패 사례(이슈 #615) 한 줄.

## 하지 않는 것

- 대기 시간(15초) 늘리기. 원인이 느린 시작인지 멈춘 시작인지 모르고, 실패 4건 모두 포트가 끝까지 안 열렸다. 다시 띄우는 쪽이 두 경우 모두 덮는다.
- 워크플로 단계 전체 재시도. 속도 초과까지 다시 돌려 진짜 느려짐을 가린다.

## 구현 담당

web-implementer. `web/scripts/dev/load-tbt.mjs`, `load-tbt.test.mjs`(새 파일), `web/package.json`, `web/scripts/dev/README.md`.

## 확인하지 않은 것

- **실패 4건의 로그가 모두 `ECONNREFUSED`라는 것은 이슈 본문에서 왔다. 실행 로그를 직접 열어 보지 않았다.**
- **두 번째 띄우기가 CI 러너에서 실제로 뜨는지는 운영 실행에서만 안다. 병합 뒤 `web-perf` 실행에서 `브라우저 다시 띄움` 줄이 찍히고 통과한 실행을 하나 찾으면 확인 끝.**
