# 538. 파일을 못 읽으면 직전 상태를 지킨다(오퍼, 배너, 푸시 구독)

이슈: https://github.com/woowacourse-teams/2026-to-discount/issues/538
분야: `api/`만. 웹과 수집 저장소는 바뀌지 않는다.

## 1. 문제

서버가 쓰는 파일 셋 가운데 하나가 없거나 잠깐 안 읽힐 때, 직전 상태를 지키지 않고 빈 상태로 바뀌는 자리가 있다. 비는 것은 성공으로 보이므로 부르는 쪽이 모른다(AGENTS.md "값을 조용히 잃는다").

| 파일 | 자리 | 지금 동작 |
|---|---|---|
| export.json | `OfferRepository.reload()` | 파일이 없으면 경고 뒤 `cache = List.of()`. 깨진 파일은 예외로 직전 목록 유지 |
| banners.yml | `BannerCatalog.read()` | 파일이 없거나(`!exists`) 내용이 비면(`root == null`) `List.of()`. `reload()`가 `true` → `bannersOk`가 초록 |
| push-state.json | `PushStateStore.load()` | `Files.readString`의 읽기 오류와 파싱, 구조 오류를 모두 `recoverDamagedState`로 보내 파일을 `.corrupt-*`로 옮긴다 |

운영에서 일어난 기록은 없다(이슈 배경).

## 2. 번지는 범위 (CHANGE-PROPAGATION)

- **배너 모양(2절)** 묶음의 "읽는 쪽"(`BannerCatalog`)을 만진다. 모양 해석(`toBanner`, 칸 이름)은 바꾸지 않으므로 만드는 쪽(tracker `banner_routine.py`), 올리는 문(beggars-ops `ops_apply.py`), 그리는 쪽(web)은 이번 작업에 넣지 않는다. 바뀌는 것은 "파일 전체를 못 읽었을 때"의 길뿐이다.
  - 단, 일부러 비우는 표기가 `banners: []`(와 기존 `banners:`)로 좁혀진다. 콘솔이 배너를 0장으로 만들 때 쓰는 모양을 구현자가 beggars-ops에서 확인할 수 없으므로 **리뷰 포인트**로 둔다(7절).
- **배너 알림 상태(push-state.json)** 묶음의 "상태"를 만진다. 파일 모양은 바꾸지 않으므로 보내는 쪽(`BannerNotificationService`)과 tracker `carry_over_open_banners`는 그대로다.
- 오퍼(export.json)는 묶음 표에 읽기 실패 항목이 없다. `BrandController.reload`가 `offers.reload()`의 예외를 그대로 올리는 것은 깨진 파일 때와 같다.

## 3. 결정

### 3-1. 오퍼

- `OfferRepository`에 "한 번이라도 읽었다" 표식(`loaded`, volatile boolean)을 둔다. 성공한 읽기 뒤에만 `true`.
- 파일이 없을 때:
  - `loaded == false`(시작, `OfferStartupLoader`): 지금처럼 경고 뒤 빈 목록. `missingFileGivesEmptyList` 그대로.
  - `loaded == true`: `cache`를 건드리지 않고 `log.error` 뒤 `IllegalStateException("export.json이 없다")`. 깨진 파일 길과 같은 예외 종류라 `POST /api/reload`가 같은 500으로 답한다.
- 표식 기준이 "목록이 비었나"가 아닌 이유: 빈 배열 `[]`을 정상으로 읽은 뒤 파일이 사라져도 실패로 알려야 한다. 비었나로 보면 그 경우가 조용히 지나간다.

### 3-2. 배너

- `read()`에서 다음 둘을 `IllegalStateException`으로 바꾼다. `reload()`가 이미 이 예외를 잡아 직전 목록 유지, `false`로 답한다.
  - `!source.exists()` → "banners.yml이 없다"
  - `root == null`(빈 파일, 공백, 주석만) → "banners.yml이 비었다"
- 일부러 비우는 길은 `banners: []`와 `banners:`(값 null) 둘을 그대로 둔다. `banners:`는 코드에 "비운 것이다"로 적힌 기존 약속이라 이번에 깨지 않는다. 이슈 할 일 2의 "`banners: []`를 쓴다"와 어긋나지 않는다.
- 시작 때: 생성자가 `reload()`를 부르고 실패를 삼키므로 파일이 없어도 앱은 뜬다(배너 0장, 로그 error). 지금과 화면은 같고 로그만 경고성으로 바뀐다.
- `dropped`, `droppedReasons`는 `read()`가 끝까지 갔을 때만 바뀌므로 실패 길에서 직전 값이 남는다. 따로 손대지 않는다.

### 3-3. 푸시 구독

손상(파일을 옮김)과 읽기 실패(파일을 둠)를 나눈다.

| 원인 | 판정 | 파일 | 메모리 |
|---|---|---|---|
| `Files.readString`의 `IOException` 가운데 `CharacterCodingException`(UTF-8 아님) | 손상 | `.corrupt-*`로 옮김(지금 그대로) | fallback |
| `JacksonException`, `valid()` 실패 | 손상 | 옮김(지금 그대로) | fallback |
| 그 밖의 `Files.readString` `IOException`(권한, I/O 오류 등) | 읽기 실패 | **그대로 둠** | 아래 |
| 파일 없음 | 지금 그대로 fallback | - | fallback |

구조로 가른다: 읽기(`Files.readString`)와 해석(`readValue`, `valid`)을 두 단계로 나눠, 어느 단계의 예외인지로 판정한다. 메시지 문구로 가르지 않는다.

읽기 실패일 때:

- **`mutate` 안(락 안에서 디스크를 다시 읽는 자리):** 예외를 던진다(`UncheckedIOException`). fallback으로 이으면 낡은 메모리를 `save()`가 디스크에 덮어써 다른 인스턴스의 변경이나 구독 전체를 지운다. 쓰기 하나가 실패하는 편이 낫다. 부르는 쪽(구독 등록 API, 발송)은 이미 저장 실패 `UncheckedIOException`을 받는 길이 있다.
- **`refresh()`(읽기 전용):** 메모리를 유지하고 `signature`를 갱신하지 않는다. 다음 호출이 다시 시도한다.
- **켜질 때(생성자):** 앱을 띄운다. 메모리는 빈 `State`, `signature = null`로 둬 첫 `refresh()`가 다시 읽게 한다. 로그 error.

켜질 때 비교(이슈 할 일 3):

| | 앱을 못 띄움(생성자에서 던짐) | 빈 메모리로 띄우고 다시 읽음(채택) |
|---|---|---|
| 서비스 | 브랜드, 오퍼까지 전부 죽음. 무중단 배포(#188)면 새 인스턴스가 안 떠 배포가 멈춤 | 배너, 오퍼는 정상. 푸시만 잠깐 비어 보임 |
| 구독 유실 | 없음 | 없음. 파일을 안 옮기고, 쓰기는 `mutate`가 디스크를 다시 읽다 실패하면 던지므로 빈 메모리가 디스크에 덮이지 않음 |
| 회복 | 사람이 고친 뒤 재시작 | 읽기가 되살아나면 다음 `refresh`/`mutate`에서 저절로 |
| 비용 | - | 회복 전 발송 판정(`activeSubscriptions`)이 0건으로 보여 그 사이 알림이 안 나갈 수 있음 |

지금 문제의 근원인 "빈 상태를 다음 저장이 굳힌다"는 `mutate`가 던지는 것으로 막히므로, 앱 전체를 죽일 까닭이 없다. 배너 카탈로그가 "부가 정보 하나가 컨텍스트를 죽이면 안 된다"(2026-08-21)로 정한 것과 같은 방향이다.

- `activeSubscriptions()`는 빈 메모리면 0건을 돌려준다. 알림 누락 위험은 로그 error로만 알린다. 발송 쪽 보류는 이번 범위 밖(8절).

## 4. 바꾸는 파일

- `api/src/main/java/com/discounttracker/offer/OfferRepository.java`
- `api/src/main/java/com/discounttracker/banner/BannerCatalog.java`
- `api/src/main/java/com/discounttracker/push/PushStateStore.java`
- 시험 셋(5절). 주석의 옛 설명("빈 목록으로 시작한다", `load` javadoc)을 새 동작에 맞춘다.

## 5. 시험

각 자리에서 "직전 상태가 남는다"를 값으로 본다. 빈 결과만 보지 않고, 먼저 값이 있었다는 양성 신호를 확인한 뒤 남았는지 본다.

**OfferRepositoryTest**
- `missingFileGivesEmptyList` 그대로 통과.
- `missingFileAfterLoadKeepsPreviousList`: 두 건 읽음(2건 확인) → 파일 삭제 → `reload()`가 `IllegalStateException` → `findAll()` 2건.
- `missingFileAfterEmptyLoadStillFails`: `[]` 읽음 → 삭제 → 예외.

**BannerCatalogTest**
- `emptyOrMissingFileIsHarmless`는 뜻이 바뀐다. 이름을 바꿔 둘로 나눈다:
  - 시작 때 없거나 빈 파일: 생성은 되고 `active()` 비고 `reload()`가 `false`.
  - `banners: []`, `banners:`는 `true`이고 비었다.
- `missingFileKeepsPreviousBanners`: 한 장 읽음(1장 확인) → 파일 삭제 → `reload()` `false` → `active()` 1장.
- `blankFileKeepsPreviousBanners`: 한 장 → 내용 `""`(그리고 주석만) → `false`, 1장.
- `BrandController` 쪽: 파일 삭제 뒤 `POST /api/reload` 응답 `bannersOk: false` 한 건(기존 컨트롤러 시험이 있으면 거기에).

**PushStateStoreTest**
- 기존 `.corrupt-*` 시험(깨진 JSON) 그대로 통과.
- 읽기 실패 재현: 파일 자리를 디렉터리로 만들거나(`Files.readString`이 `IOException`) 권한을 뺀다. 디렉터리 쪽이 CI 사용자 권한에 기대지 않아 낫다. 단 `Files.exists`가 참이어야 한다.
  - `readErrorDoesNotQuarantine`: 구독 하나 저장 → 읽기 실패 상태 → `activeSubscriptions()` 1건 유지, `.corrupt-*` 없음, 원래 파일 남음.
  - `readErrorFailsMutateWithoutOverwriting`: 같은 상태에서 `upsert`가 `UncheckedIOException`.
  - `startupReadErrorStartsEmptyAndRecovers`: 구독 저장된 파일 → 읽기 실패 상태로 새 store 생성(예외 없음, 0건) → 읽기 회복 → `activeSubscriptions()` 1건.
  - `invalidUtf8IsQuarantined`: UTF-8이 아닌 바이트 → 옮겨짐.
- 디렉터리 방식이 `refresh`의 시그니처와 엉키면 구현자가 `Files`를 감싼 작은 읽기 함수(패키지 범위)를 시험에서 바꿔 끼우는 길을 써도 된다.

## 6. 하지 않는 것

- export.json, banners.yml, push-state.json의 모양 변경.
- `BrandController.reload`의 응답 칸 추가.
- 푸시 읽기 실패 동안 발송을 미루는 장치.

## 7. 리뷰 포인트

- **beggars-ops 콘솔이 배너를 0장으로 만들 때 빈 파일이나 키 없는 파일을 쓰지 않는가(`banners: []`나 `banners:`를 쓰는가). 확인하지 않음.** 빈 파일을 쓴다면 이 변경 뒤 그 reload가 `false`로 답해 알림이 멈춘다.
- 켜질 때 푸시 읽기 실패에서 앱을 띄우는 쪽(3-3)으로 정해도 되는가.

## 8. 후속 후보

- 푸시 상태를 못 읽는 동안 발송 판정을 미루기: 빈 메모리로 0건 발송이 나지 않게. 이번 이슈의 직전 상태 유지와 별개.

## 바뀐 결정 (2026-12-30)

시작할 때 깨진 파일을 만나면 옮기고 빈 상태로 시작하던 것을 바꿨다. 파일을 그대로 두고 푸시만 멈춘다. 이유와 동작은 `api/docs/decisions/ADR-013-inter-process-file-lock.md`의 "변경" 절에 있다.
