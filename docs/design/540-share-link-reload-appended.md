# 540 배포 중에 만든 공유 링크를 본 서버도 찾는다

이슈: [#540](https://github.com/woowacourse-teams/2026-to-discount/issues/540)

## 문제

`api/src/main/java/com/discounttracker/sharing/ShareLinkStore.java`는 원장(`share-links.jsonl`)을 생성자에서 한 번만 읽는다. `find`는 메모리만 보고, `create`도 잠금을 잡은 뒤 메모리의 `codes`만 본다.

배포 중에는 두 프로세스가 같은 원장을 쓴다. 임시 인스턴스가 본 인스턴스 기동 뒤에 링크를 만들면:

- 본 인스턴스의 `find`가 그 코드를 모름 → 다음 재시작까지 404.
- 본 인스턴스의 `create`가 같은 대상에 새 코드를 하나 더 씀 → 대상 하나에 코드 둘(둘 다 유효하지만 "대상당 코드 하나" 불변식 깨짐).

실제 404 기록은 확인하지 않았다(이슈 배경). 원인은 코드 구조로만 확인했다.

## 번지는 범위

`docs/CHANGE-PROPAGATION.md`에 `ShareLinkStore`나 공유 링크 원장이 든 묶음은 없다(쿠팡이츠 공유 링크 묶음은 웹의 외부 링크로 이 원장과 무관). 원장 형식, `Entry`/`Target`, 컨트롤러 응답은 바꾸지 않으므로 `ShareLinkController`와 웹은 손대지 않는다.

## 설계

### 상태 추가

- `long readOffset`: 지금까지 반영한 바이트 위치. 마지막 완결 줄(`\n`)의 끝.

### `refreshIfGrown()` (private, `synchronized` 메서드 안에서만 부름)

1. `Files.exists(path)`가 아니면 반환.
2. `size = Files.size(path)`. `size <= readOffset`이면 반환(파일을 읽지 않음 — 할 일 2).
3. `FileChannel`로 `readOffset`부터 `size`까지 읽는다.
4. 마지막 `\n`까지만 줄로 나눠 처리하고 `readOffset`을 그 뒤로 옮긴다. 끝에 `\n` 없는 꼬리는 다른 프로세스가 쓰는 중일 수 있으니 다음 번에 다시 읽는다.
5. 각 줄은 생성자와 같은 규칙으로 처리한다(한 메서드 `apply(String line)`로 뽑아 생성자와 공유):
   - 빈 줄 건너뜀, `JacksonException`은 경고 후 건너뜀.
   - 형식이 틀린 레코드는 생성자에서는 지금처럼 `IllegalStateException`. 새로 붙은 줄에서는 요청을 죽이지 않도록 경고 후 건너뜀.
   - `entries.put`, `codes.putIfAbsent`(같은 대상이 두 번 적혔으면 먼저 적힌 코드가 대표. 두 코드 모두 `find`로 찾힘).

생성자는 `readOffset = 0`에서 `refreshIfGrown()`과 같은 경로로 읽는다. 단, 생성자의 꼬리 처리: 끝에 `\n` 없는 줄은 지금 동작(반쪽 줄을 깨진 줄로 건너뜀)과 달리 오프셋을 그 앞에 둔다. 그 뒤 `create`가 append하면 반쪽 줄과 새 줄이 한 줄로 붙어 파싱 실패할 수 있으므로, `createLocked`는 쓰기 전에 파일이 `\n`으로 끝나지 않으면 `\n`을 먼저 붙이고 그 꼬리를 건너뛴 것으로 처리한다(잠금 안이라 쓰는 중인 다른 프로세스는 없음).

### 부르는 자리

- `find(code)`: 메모리에 없을 때만 `refreshIfGrown()` 후 다시 조회. 있는 코드는 파일을 보지 않는다.
- `createLocked(target)`: 잠금을 잡은 직후, `codes` 조회 전에 `refreshIfGrown()`. 잠금 안이라 다른 프로세스의 완결 줄이 모두 보이므로 같은 대상에 코드가 둘 생기지 않는다.
- 쓴 뒤 `readOffset`을 새 파일 크기로 옮긴다(자기 줄을 다시 읽지 않음).

### 하지 않는 것

- `find`에 프로세스 사이 잠금을 걸지 않는다. 읽기는 완결 줄만 반영하면 충분하다.
- 주기적 재읽기, 파일 감시 없음.
- 원장 축소(truncate)나 교체는 다루지 않는다. `size < readOffset`이면 아무것도 하지 않는다(현재 그런 경로 없음).

## 시험 (`ShareLinkStoreTest`에 추가)

1. `findsLinkCreatedByOtherStoreOnSamePath`: 같은 파일로 저장소 A, B 생성 → A가 `create` → B의 `find`가 그 대상을 돌려줌.
2. `sameTargetFromBothStoresYieldsOneCode`: A가 `create(t)` → B가 `create(t)` → 같은 코드, 파일 줄 수 1.
3. `missingCodeDoesNotRereadUnchangedFile`: 파일 크기가 그대로일 때 없는 코드를 여러 번 물어도 결과 `null`, 그 사이 다른 저장소가 줄을 붙이면 다음 `find`부터 찾힘(크기 기준 동작을 결과로 고정).
4. `partialTailIsReadAfterCompletion`: 파일 끝에 `\n` 없는 반쪽 줄을 직접 써 둔 뒤 `find`는 그 코드를 모름 → 나머지와 `\n`을 붙이면 찾음.

기존 `ShareLinkStoreTest`, `ShareLinkStoreAuditTest`, `ShareLinkControllerTest`가 그대로 통과해야 한다(끝 조건).

두 저장소는 같은 JVM에서 돌지만 `InterProcessFileLock`은 JVM 잠금과 파일 잠금을 함께 잡으므로 순서는 실제 두 프로세스와 같다. 별도 프로세스 시험은 두지 않는다.

## 구현 범위

- 고침: `ShareLinkStore.java`, `ShareLinkStoreTest.java`만.
- 구현자: api-implementer.
