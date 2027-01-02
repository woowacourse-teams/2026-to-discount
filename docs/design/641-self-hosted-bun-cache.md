# 641. 자체 실행기에서 Claude 액션의 bun 부품을 저장해 다시 쓴다

이슈: https://github.com/woowacourse-teams/2026-to-discount/issues/641

## 문제

세션 워크플로 여섯 개(`wf-design`, `wf-followups`, `wf-implement`, `wf-reflect`, `wf-review`, `wf-summary`)는 `빈 HOME` 단계에서 `HOME=$RUNNER_TEMP/home`으로 바꾼다. bun의 전역 캐시 기본 위치(`$HOME/.bun/install/cache`)도 따라서 매번 비고, `claude-code-action` 안의 `bun install`이 부품 약 140개를 새로 받는다. 자체 실행기에서 이 단계가 `Fail extracting tarball for "@anthropic-ai/claude-agent-sdk-linux-x64"`로 가끔 끝난다(2026-12-15부터 6건).

## 결정

1. **자체 실행기에서만 캐시 폴더를 고정한다.** `빈 HOME` 단계가 HOME을 바꾸기 전에, `runner.environment == 'self-hosted'`이면 `BUN_INSTALL_CACHE_DIR`을 원래 사용자 홈 아래 고정 폴더로 `$GITHUB_ENV`에 적는다. GitHub 호스트에서는 아무것도 적지 않는다(지금과 같음).
2. **폴더는 실행기마다 나눈다.** 경로는 `$HOME/.cache/wf-bun/$RUNNER_NAME`. bun 문서는 전역 캐시를 여러 프로세스가 동시에 써도 안전하다고 보장하지 않으며, 이 세션은 문서를 확인할 수단이 없다. 실행기 한 개는 한 번에 잡 하나만 돌므로 실행기별 폴더는 동시 쓰기가 생기지 않는다. 공유가 안전하다고 확인되더라도 잃는 것은 실행기 수만큼의 디스크(수백 MB 단위)뿐이다.
3. **폴더에는 bun 캐시만 들어간다.** `BUN_INSTALL_CACHE_DIR`은 bun이 내려받은 패키지 압축 해제본만 둔다. HOME은 그대로 `$RUNNER_TEMP/home`이라 `~/.claude` 설정, 인증 파일, 세션 기록은 고정 폴더에 닿지 않는다. bun 실행 파일 자체(setup-bun의 `no-cache: true`)는 바꾸지 않는다.
4. **옛 판 지우기: 30일마다 통째로 비운다.** 캐시는 언제 지워도 다시 받으면 되는 것이므로 판별 지우기를 하지 않는다. 폴더 안 `.stamp` 파일이 없거나 30일 안에 찍힌 것이 아니면(`find -mtime -30`에 걸리지 않으면) 폴더를 지우고 다시 만든 뒤 `.stamp`를 새로 찍는다. 폴더를 준비하지 못하면 `BUN_INSTALL_CACHE_DIR`을 적지 않고 전처럼 새로 받는다. 한 달에 한 번 첫 실행만 전부 새로 받는다.
5. **실패 시 재시도는 이번에 넣지 않는다.** 끝 조건의 14일 관찰에서 1건이라도 나면 후속 이슈로 검토한다.

### 단계 모양(여섯 파일 같은 줄)

```yaml
      - name: 빈 HOME
        env:
          SELF_HOSTED: ${{ runner.environment == 'self-hosted' }}
        run: |
          # 자체 실행기만 bun 캐시를 원래 홈 아래 실행기별 폴더에 둔다(#641). 세션 설정은 빈 HOME에 남는다.
          if [ "$SELF_HOSTED" = true ]; then
            c="$HOME/.cache/wf-bun/${RUNNER_NAME:-default}"
            # 폴더를 준비하지 못하면 적지 않는다. 그러면 전처럼 새로 받는다.
            if [ -n "$(find "$c/.stamp" -mtime -30 2>/dev/null)" ] || { rm -rf "$c" && mkdir -p "$c" && touch "$c/.stamp"; }; then
              echo "BUN_INSTALL_CACHE_DIR=$c" >> "$GITHUB_ENV"
            fi
          fi
          mkdir -p "$RUNNER_TEMP/home" && echo "HOME=$RUNNER_TEMP/home" >> "$GITHUB_ENV"
```

- `$HOME`은 이 단계 안에서는 아직 원래 사용자 홈이다(`$GITHUB_ENV`는 다음 단계부터 적용).
- 실행기 이름에 `/`가 들어가는 경우는 고려하지 않는다(GitHub 실행기 이름 규칙상 없음).

## 바꿀 곳

| 파일 | 변경 |
|---|---|
| `.github/workflows/wf-design.yml`, `wf-followups.yml`, `wf-implement.yml`, `wf-reflect.yml`, `wf-review.yml`, `wf-summary.yml` | `빈 HOME` 단계를 위 모양으로 바꾼다. 바로 위 주석 두 줄은 둔다 |
| `scripts/test_wf_shell_steps.py` | `BunCacheStepTest` 추가 |
| `docs/CHANGE-PROPAGATION.md` | 새 묶음 "세션 빈 HOME과 bun 캐시" 추가 |

### 시험(`BunCacheStepTest`)

- 여섯 파일의 `빈 HOME` 단계 본문(`run`)과 `env`가 글자까지 같다(기존 `step()` 도우미로 꺼내 비교).
- 그 본문을 `run()`으로 실제로 돌린다.
  - `SELF_HOSTED=true`, 임시 `HOME`, `RUNNER_NAME=r1`이면 `GITHUB_ENV`에 `BUN_INSTALL_CACHE_DIR=<HOME>/.cache/wf-bun/r1`과 `HOME=<RUNNER_TEMP>/home`이 둘 다 있고 `.stamp`가 생긴다. 캐시 경로가 `$RUNNER_TEMP/home` 아래가 아니다.
  - `SELF_HOSTED=false`이면 `BUN_INSTALL_CACHE_DIR` 줄이 없다(양성 신호: 같은 실행에서 `HOME=` 줄은 있음).
  - 원래 `HOME`이 폴더가 아니어서 준비에 실패하면 단계는 성공하고 `HOME=` 줄만 남는다.
  - `.stamp`를 40일 전으로 돌리고 폴더에 파일 하나를 두면, 다시 돌린 뒤 그 파일이 없고 `.stamp`가 새로 생긴다. 10일 전이면 파일이 남는다.

## 묶음

`docs/CHANGE-PROPAGATION.md`에서 여섯 파일이 함께 갖는 단계는 16절(`origin 주소 되돌리기`)과 같은 꼴이다. 이번 변경은 `빈 HOME` 단계 하나만 건드리고 그 단계는 기존 묶음에 없으므로 새 묶음을 만든다. 막는 것은 위 시험. 다른 묶음(15절 권한 판정, 세션 커밋 보관)은 건드리지 않는다.

## 끝 조건 확인 방법

- 병합 뒤 자체 실행기에서 같은 실행기로 도는 두 번째 세션의 Claude 액션 로그에서 `bun install` 소요가 첫 번째보다 짧다.
- 병합 뒤 14일 동안 `Fail extracting tarball` 0건.

## 하지 않는 것

- setup-bun `no-cache` 변경, 빈 HOME 폐지, 재시도 루프.

## 위험

- 내려받기가 끊긴 것은 캐시에 남지 않는다. bun 1.3.14는 임시 폴더에 풀고 무결성 검사를 통과한 뒤에만 옮긴다(`TarballStream.zig`). 다만 저장분이 있는지는 폴더 유무로만 보므로, 정전 등으로 파일이 깨지면 다음 실행도 실패할 수 있다. 반복되면 그 실행기 폴더를 지우면 된다(30일 규칙과 같은 `rm -rf`).
- 워크플로 파일이 바뀌므로 열린 PR은 main을 합치기 전까지 자동 리뷰가 `Workflow validation failed`로 실패할 수 있다.
