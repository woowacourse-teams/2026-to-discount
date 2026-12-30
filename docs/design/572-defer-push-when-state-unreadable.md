# 572. 푸시 상태를 못 읽는 동안 신규 오퍼 알림 발송 판정을 미룬다

이슈: #572 · 출처: #553(이슈 #538), 설계 `docs/design/538-keep-state-on-missing-file.md` 3-3절, 8절

## 1. 목표

`NewOfferNotificationService.prepare`가 "구독 0건"과 "상태 파일을 못 읽음"을 구조로 구분한다. 못 읽었으면 그날 알림을 완료로 저장하지 않고 다음 주기(1초 뒤)에 다시 판정한다.

## 2. 지금 동작 (코드 읽기)

- `PushStateStore.refresh()`는 읽기 실패(`UncheckedIOException`)를 삼키고 메모리를 유지한다. 실패 여부는 `readFailing` 필드에만 남고 호출자에게 가지 않는다.
- `activeSubscriptions()`는 `refresh()` 뒤 메모리의 구독을 돌려준다. 낡은 목록인지 알 수 없다.
- `prepare()` 98~101행: 목록이 비면 `saveDailyOffer(date, completed)`. 저장은 `mutate`가 디스크를 다시 읽으므로, 그 읽기가 성공하면 완료가 기록된다.

### 2-1. 잘못 완료되는 순서 (재현 대상)

`mutate`가 성공하면 메모리가 디스크로 갱신되므로, 메모리가 "구독 0건"이려면 마지막 정상 읽기 이후 **다른 프로세스**(무중단 배포 때 두 번째 인스턴스, #192)가 구독을 더했거나, 서버가 읽기 실패로 빈 메모리로 시작한 경우다. 그중 아래 순서만 같은 `prepare` 안에서 앞선 `mutate`를 거치지 않는다.

1. 오늘 `dailyOffers` 칸이 이미 있고 `target`도 정해져 있음(앞 주기에 저장됨). `plan()`과 대상 저장이 `mutate`를 부르지 않음.
2. 메모리의 활성 구독이 0건(마지막 정상 읽기 시점 기준). 디스크에는 1건 이상.
3. `activeSubscriptions()`의 `refresh()` 읽기 실패 → 빈 목록 반환.
4. 바로 뒤 `saveDailyOffer(completed)`의 `mutate` 읽기 성공 → 완료 저장. 발송 없음.

재현 시험: `PushStateStore.readText`를 패키지 범위에서 재정의한 하위 클래스로 n번째 호출만 실패시킨다. 디스크 파일은 시험이 직접 써서 "다른 프로세스가 구독 추가"를 흉내 내고, 먼저 디스크 구독이 1건 이상인지 단언한 뒤 위 순서를 돌린다. 단언: `dailyOffer(date).complete()`가 true이고 `sender` 호출 0회(지금 코드에서 실패해야 할 시험).

**재현되지 않으면**(위 순서가 코드 경로상 불가능하다고 판명되면) 구현하지 않고, 시험과 함께 근거를 이슈에 남기고 닫는다(이슈 결정 2026-12-24).

## 3. 변경

### 3-1. `PushStateStore`: 읽기 결과를 구조로 돌려준다

- 새 반환 형 `SubscriptionsRead`(sealed interface, `push` 패키지)
  - `Read(List<PushSubscription> active)`: 이번 호출의 `refresh()`가 디스크를 읽었거나, 파일이 마지막 정상 읽기 뒤 바뀌지 않음.
  - `Unreadable()`: 마지막 읽기 시도가 읽기 오류(`IOException`, `CharacterCodingException` 제외)로 끝남.
- 새 메서드 `readActiveSubscriptions()`: `refresh()` 뒤 `readFailing`이면 `Unreadable`, 아니면 기존 `activeSubscriptions()`와 같은 목록(불허 endpoint 비활성화 포함)을 `Read`로.
  - 판정 근거는 `readFailing`(load의 읽기 단계 예외 종류로 세움). 오류 문구를 보지 않는다.
  - 시작 때 읽기 실패로 빈 메모리로 뜬 경우도 `readFailing == true`라 `Unreadable`.
  - 파일이 없을 때(`Files.exists` false)는 #538대로 메모리 유지이고 읽기 오류가 아니다. `readFailing`을 건드리지 않는다(이 변경 범위 밖).
- 기존 `activeSubscriptions()`는 그대로 둔다(다른 호출자 동작 불변). `prepare`만 새 메서드로 바꾼다.
- 대안으로 본 것: `refresh()`가 예외를 던지게 바꾸기. 읽기 전용 경로(`track`, `pending`, `wasDelivered`) 전부의 동작이 바뀌어 #538 결정(읽기 전용은 메모리 유지)과 부딪힌다. 채택 안 함.

### 3-2. `NewOfferNotificationService.prepare`

```
switch (store.readActiveSubscriptions()) {
  case Unreadable u -> { unreadableDate = date; 첫 건만 warn 로그; return null; }  // 저장 없음
  case Read r when r.active().isEmpty() -> 기존대로 completed 저장
  case Read r -> 기존대로 begin 저장, Batch 반환
}
```

- `Unreadable`이면 `saveDailyOffer`를 부르지 않는다. 상태는 완료도 시작도 아님 → 다음 1초 주기에 다시 판정.
- 읽기가 되살아나면 같은 구간 안에서 `Read`가 나와 그대로 발송.
- 로그: 날짜마다 첫 `Unreadable`에서 warn 한 건(`신규 오퍼 Push 판정 보류: 상태를 읽지 못함 date=`). 스택은 store의 error 로그가 이미 남긴다.

### 3-3. 발송 구간(11:00~11:30 KST) 끝까지 못 읽을 때

- 정한 동작: **그날 알림은 보내지 않는다.** 구간 밖 발송은 하지 않는다(구간이 제품 규칙). 완료로도 저장하지 않는다(디스크를 못 읽으면 어차피 쓸 수 없음).
- 로그: 구간이 끝난 뒤 첫 `prepare`(75행 조기 반환 직전)에서 `unreadableDate`가 오늘이고 그날 상태가 완료가 아니면 error 한 건: `신규 오퍼 Push 미발송: 발송 구간 끝까지 상태를 읽지 못함 date=`. 남긴 뒤 `unreadableDate`를 비워 한 번만.
  - 그날 상태 확인은 메모리 기준(`plan` 재호출 없이, 읽기 실패 중일 수 있으므로). 읽기가 되살아나 이미 발송 완료됐으면 `unreadableDate`는 `Read` 성공 때 비운다.
- `unreadableDate`는 메모리 필드다. 재시작하면 사라져 미발송 error 로그가 빠질 수 있음. 허용(store의 읽기 실패 error는 남음).

## 4. 시험 (`NewOfferNotificationServiceTest`, `PushStateStoreTest`)

1. 재현(2-1). 구현 전 실패, 구현 뒤 통과(완료 아님, 발송 0회).
2. 읽기 실패 동안 여러 주기를 돌려도 `dailyOffer(date).complete()`가 false.
3. 구독 1건 이상을 먼저 단언 → 읽기 실패 몇 주기 → 읽기 복구(구간 안) → `sender` 1회, 완료 저장.
4. 읽기 성공, 구독 정말 0건 → 지금처럼 완료 저장(회귀 방지).
5. 구간 끝까지 실패 → 구간 뒤 주기에서 미발송 error 로그 한 건(로그 캡처), 완료 저장 없음.
6. `PushStateStoreTest`: 시작 때 읽기 실패 → `readActiveSubscriptions()`가 `Unreadable`. 손상 파일(파싱 실패)은 `Read`(#538의 격리 경로, 읽기 오류 아님).

끝 조건: `api/gradlew -p api test` 전체 통과.

## 5. 번지는 범위 (CHANGE-PROPAGATION)

- 묶음 5 "알림"의 보내는 쪽(`NewOfferNotificationService`)과 상태(`push-state.json`)만 고친다.
- 같은 묶음의 tracker `carry_over_open_banners`, beggars-ops `check_notification_fields`(창 07~22시)는 배너 알림 칸 이야기다. 이번 변경은 파일 형식, 칸, 창 값을 바꾸지 않아 손대지 않는다.
- 상태 파일 형식 불변 → 두 인스턴스가 옛 판과 새 판으로 섞여 돌아도 호환.

## 6. 하지 않는 것

- `track`, `pending`, `wasDelivered` 등 다른 읽기 전용 경로의 실패 알림.
- 파일이 없을 때의 판정 변경.
- 구간 밖 보충 발송.

## 바뀐 결정 (2026-12-30)

시작할 때 깨진 파일을 만나면 옮기고 빈 상태로 시작하던 것을 바꿨다. 파일을 그대로 두고 푸시만 멈춘다. 이유와 동작은 `api/docs/decisions/ADR-013-inter-process-file-lock.md`의 "변경" 절에 있다.
