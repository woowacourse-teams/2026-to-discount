# 583. 브랜드 목록과 배너 목록을 입력이 바뀔 때만 다시 조립한다

이슈: #583 · 출처 항목: 2026-12-26-api-brands-banners-cache.md · 비슷한 선례: `InsightService`(입력 참조 동일성 + 날짜로 결과를 들고 있음, 57~62행)

## 1. 목표

`GET /api/brands`(`BrandComparisonService.compare()`)와 `GET /api/banners`(`BannerCatalog.active()`)는 입력 묶음이 직전 계산 때와 같으면 계산하지 않고 들고 있던 불변 목록을 돌려준다. 응답 본문은 바뀌지 않는다. 새 의존성은 넣지 않는다(Spring Cache, Caffeine 안 씀).

## 2. 지금 동작 (코드 읽기)

### 2-1. 결과를 정하는 입력 전부

`compare()`가 읽는 것을 코드에서 하나씩 짚었다.

| 입력 | 어디서 | 바뀌는 때 | 동일성으로 잡을 수 있나 |
| --- | --- | --- | --- |
| 원장 | `OfferRepository.findAll()` → `volatile List cache` | `reload()`가 새 `List.of(...)`로 갈아끼움 | 예. 참조가 바뀜 |
| 배너 | `BannerCatalog.all`(volatile) | `reload()`가 새 `List.copyOf`로 갈아끼움. 실패하면 그대로 | 예 |
| 이력 | `HistoryRepository.current()`(volatile) | `reload()` | 예 |
| 인기 | `PopularityIndex.byOffer`(volatile 배열) | `reload()`. **`liveCounts()` 안의 `refreshIfStale()`이 10분마다 부름** | 예. 다만 아래 2-2 |
| 브랜드 정본 | `BrandCatalog` | 기동 때만(reload 없음) | 열쇠에 안 넣음 |
| 링크 없는 앱 숨김, 배너 묶기 | `unlinkedHidden`, `groupFold` | 기동 때만(설정값) | 열쇠에 안 넣음 |
| 시각 | `LocalDate.now(clock)`(187행), `LocalTime.now(clock)`(285행), `BannerOffers.of(.., clock)`, `activeMembers()`의 `LocalDateTime.now(clock)` | 계속 | 아래 2-3 |

`warnedCertainty`는 출력에 영향이 없다(경고 로그를 한 번만 찍는 집합). 계산을 덜 하면 같은 경고가 덜 찍힐 뿐이고 집합이 이미 중복을 막는다.

### 2-2. 인기 집계 갱신이 `compare()` 안에 숨어 있다

`PopularityIndex`는 스케줄러가 없다. `liveCounts()`가 부를 때마다 `refreshIfStale()`로 10분이 지났는지 보고 다시 센다. 결과를 들고 있으면 `liveCounts()`가 안 불려 **인기 집계가 영영 안 바뀐다**. 그래서 열쇠를 집기 전에 갱신 판정을 먼저 돌려야 한다(3-2).

### 2-3. 초 단위로 바뀌는 입력이 있나

- 오픈 시각(`FirstComeLinkFilter.opensAt`): 정규식이 `오전/오후 N시 (M분)` 이라 분 단위다. 분으로 잘라도 된다.
- 원장 만료(`isExpired(today)`), 오늘 관측(`ledgerFirstComeSoldOutToday`), 소진일(`Banner.resolvedFor(today)`), 신규 판정(`novelty(.., today)`): 날짜 단위.
- **배너 기간(`Banner.activeAt`)은 초 단위다.** `startsAt`, `endsAt`이 `LocalDateTime`이고 파일에 초까지 적힌다(`endsAt: 23:59:59`가 흔하다). 시각을 분으로만 자르면 `09:00:30` 시작 배너가 09:01에야 뜨고, `12:30:30` 끝 배너가 12:31까지 남는다.
  - 그래서 분 자름에 더해 "다음 배너 경계"까지만 유효하게 한다(3-3). 초 단위로 바뀌는 입력은 이것 하나다.

### 2-4. 부르는 쪽

- `BrandController.brands()`(홈마다).
- `NewOfferNotificationService` 88, 175, 206행. 받은 목록을 `candidates(...)`로 거르기만 하고 고치지 않는다(이 설계에서 시험으로 박는다).
- `BannerController`(29행)와 `/api/reload` 응답의 `banners.active().size()`.

지금 `compare(records)`는 `new ArrayList`를 돌려주고 `BrandComparison.offers`도 `new ArrayList`다. 들고 있는 결과를 그대로 주면 부르는 쪽이 고쳐 다음 요청이 오염될 수 있다.

## 3. 변경

### 3-1. 입력 묶음 `ComparisonInputs`(comparison 패키지, record)

```
record ComparisonInputs(
    List<OfferRecord> ledger,      // offers.findAll() 참조
    List<Banner> banners,          // banners.snapshot() 참조(새 메서드, 복사 없음)
    OfferHistory history,          // history.current() 참조
    Object popularity,             // popularity.snapshot() 참조(새 메서드, 3-2)
    Instant at)                    // clock.instant() 한 번
```

- `compare()`는 맨 앞에서 이 다섯을 **한 번에** 집고, 계산은 집은 값만 쓴다. 계산 도중 `reload()`가 끼어도 옛 입력으로 만든 결과는 옛 입력 열쇠로만 저장된다(이슈 할 일 3).
- 열쇠 비교는 앞 넷은 참조 동일성(`==`), 시각은 3-3의 유효 구간 안인지로 본다. `equals`로 목록 내용을 비교하지 않는다(비용이 계산과 같아짐).
- `BannerCatalog.snapshot()`: `all` 참조를 그대로 돌려준다. 기존 `all()`은 `List.copyOf`라 이미 불변 목록이면 같은 참조가 나오지만 그것은 JDK 구현 세부라 기대지 않는다.

### 3-2. 인기 집계: 갱신 판정을 먼저, 그 판을 계산에 넘긴다

- `PopularityIndex.snapshot()`(public): `refreshIfStale()` 뒤 `byOffer` 배열 참조를 돌려준다. 이 참조가 열쇠다. 10분 갱신이나 `/api/reload`의 `popularity.reload()`가 새 배열을 넣으면 열쇠가 바뀐다.
- `liveCounts(Object snapshot, String brand, Set<String> live)` 겹메서드: 넘겨받은 판으로 센다. 기존 `liveCounts(brand, live)`는 `liveCounts(snapshot(), brand, live)`로 남긴다(다른 호출자 동작 불변).
- 형은 `Object` 대신 `PopularityIndex.Snapshot`(배열을 감싼 record)으로 해도 된다. 구현자가 고른다. 배열을 밖에 그대로 내보내지는 않는다.
- `popularity == null`(테스트) 이면 열쇠 자리는 `null`, 계산은 지금처럼 0.

### 3-3. 시각: 분 자름 + 다음 배너 경계

계산할 때 결과와 함께 `validUntil`을 저장한다.

```
validUntil = min(
    at을 분으로 자른 값 + 1분,
    banners 중 at보다 뒤인 startsAt,            // 그 순간 켜짐
    banners 중 endsAt + 1나노 가 at보다 뒤인 것  // activeAt이 !isAfter(endsAt)라 endsAt 다음 순간 꺼짐
)
```

- 다음 요청은 `start <= now < validUntil` 이고 앞 넷이 같으면 들고 있던 결과를 쓴다. `start`는 계산에 쓴 `at`을 분으로 자른 값. 시계가 뒤로 가면(`now < start`) 다시 계산한다.
- 분 경계를 넣었으므로 오픈 시각(분 단위)과 날짜 변경(자정은 분 경계)은 따로 셀 필요가 없다.
- 계산 안의 시각은 전부 `at` 하나에서 낸다: `Clock fixed = Clock.fixed(at, clock.getZone())`를 만들어 `BannerOffers.of(.., fixed)`, `LocalDate.now(fixed)`, `LocalTime.now(fixed)`에 쓴다. `BannerCatalog.activeMembers()`에는 시각과 배너 판을 받는 겹메서드 `activeMembers(List<Banner> all, LocalDateTime now)`를 내고 기존 것은 그것을 부른다.
  - 지금은 한 요청 안에서 시각을 네 번 따로 읽어 분 경계에서 서로 다른 시각이 섞일 수 있다. 이 변경으로 한 번이 된다(응답 차이는 경계의 수 ms뿐, 계약 시험에 영향 없음).

### 3-4. 한 번만 계산(single-flight)

```
private volatile Memo memo;   // record Memo(ComparisonInputs key, Instant start, Instant validUntil, List<BrandComparison> body)

public List<BrandComparison> compare() {
    ComparisonInputs in = capture();
    Memo m = memo;
    if (m != null && m.matches(in)) return m.body();
    synchronized (this) {
        m = memo;
        if (m != null && m.matches(in)) return m.body();
        // 잠근 안에서 다시 집지 않는다: in으로 계산해야 in의 열쇠로 저장된다
        List<BrandComparison> body = freeze(compute(in));
        memo = new Memo(in, start(in.at()), validUntil(in), body);
        return body;
    }
}
```

- 같은 때 들어온 요청은 잠금에서 기다렸다가 두 번째 확인에서 결과를 받는다(이슈 할 일 5).
- 잠금에서 기다리던 요청이 더 새 입력(`reload` 직후)을 집었으면 두 번째 확인이 틀려 다시 계산한다. `/api/reload` 응답 뒤 첫 요청은 `reload`가 갈아끼운 참조를 집으므로 반드시 새 목록이다(이슈 할 일 3).
- 저장은 덮어쓰기 한 칸이다. 옛 입력으로 계산하던 요청이 늦게 끝나 `memo`를 옛 열쇠로 덮어도, 다음 요청의 열쇠가 안 맞아 다시 계산할 뿐 틀린 값이 나가지 않는다.
- 계산 중 예외는 저장하지 않고 그대로 올린다(지금과 같음).
- 패키지 범위 `compare(List<OfferRecord>)`(시험용)는 들고 있지 않는다. 지금처럼 매번 계산한다. 다만 배너, 이력, 인기를 `capture()`로 집은 값으로 쓰도록 `compute`를 공유한다.

### 3-5. 불변으로 돌려주기

- `freeze`: 바깥 목록은 `List.copyOf`, 각 `BrandComparison`의 `offers`도 `List.copyOf`. `BrandComparison` 생성자(compact)에서 `offers = List.copyOf(offers)`로 하면 한 곳으로 끝난다. 구현자는 `BrandComparison`, `Offer`에 다른 가변 칸(List, Map, 배열)이 있는지 확인하고 있으면 같은 식으로 막는다.
- 지금 `BrandComparison`을 만든 뒤 `offers`를 고치는 코드가 있으면(검색: `.offers().add`, `.offers().set`, `.offers().remove`, `sort`) 그 자리를 새 객체로 바꾼다.
- 시험: `compare().add(..)`, `compare().get(0).offers().add(..)`가 `UnsupportedOperationException`.

### 3-6. `BannerCatalog.active()`

- 같은 방식, 열쇠는 `all` 참조 + 시각 유효 구간(3-3과 같은 함수를 `Banner` 목록으로 계산). `groupFold`는 기동 때만 정해져 열쇠에 안 넣는다. `setGroupFold`가 불리면 `memo`를 비운다(시험이 기동 뒤 바꿀 수 있어서).
- `active()`는 이미 `List.copyOf`를 돌려준다(묶기 끔 경로의 `members`는 `.toList()`라 불변). 그대로 둔다.
- `brokenGroupsLogged`는 로그 한 번용이라 영향 없음.
- `/api/reload` 응답의 `banners.active().size()`는 `reload()`가 `all`을 바꾼 뒤 부르므로 새 열쇠로 다시 계산된다.

### 3-7. 대안으로 본 것

- 원장, 배너, 이력에 세대 번호(`long version`)를 두기: 참조 동일성과 같은 정보를 칸 셋 더 들여 적는다. `reload` 실패 때 번호를 올리지 않게 하는 규칙이 셋 더 생긴다. 채택 안 함.
- `reload()`에서 `memo`를 비우기(무효화): 열쇠를 집는 순간과 비우는 순간 사이 경쟁(옛 계산이 비운 뒤에 저장)이 생겨 이슈 할 일 3을 못 지킨다. 그리고 10분 인기 갱신, 시각 변화는 `reload`를 안 탄다. 채택 안 함.
- 시각을 분이 아니라 다음 변화 시각만으로 계산: 오픈 시각이 원장 문장(`badge`, `conditions`) 안에 있어 모든 오퍼를 훑어야 한다. 분 경계 하나면 충분하다.

## 4. 시험

`BrandComparisonServiceTest`(조절 가능한 `MutableClock` 또는 기존 시험 시계), `BannerCatalogTest`. 계산 횟수는 `compute`를 감싼 패키지 범위 계수기(`int computations()`)나 `OfferRepository`를 감싼 시험 대역의 `findAll` 호출 수가 아니라 **계산 자체의 횟수**로 센다(열쇠 집기에서도 `findAll`이 불리므로).

1. 같은 분, 같은 입력의 두 번째 `compare()`는 계산 0회이고 같은 참조를 돌려준다.
2. 원장 `reload()` 뒤 새 값(브랜드 하나를 더한 export로). 먼저 첫 결과에 그 브랜드가 없음을 단언.
3. 배너 `reload()` 뒤 새 값. 소진일(`soldOutOn: 오늘`)을 단 배너로 갈아끼우면 바로 그 오퍼가 소진. 갈아끼우기 전 같은 배너가 열림임을 먼저 단언.
4. 이력 `reload()` 뒤 `isNew`가 바뀜.
5. 인기: 시계를 10분 넘게 민 뒤 누름을 더한 이벤트 원장으로 새 수치. 10분 안이면 계산 0회.
6. 선착순 "오후 3시 오픈": 14:59에 오픈 전 링크(허브), 15:00에 원래 링크. 같은 분 안 두 번째는 계산 0회.
7. 날짜: 23:59에 만료일이 오늘인 오퍼가 있음 → 다음날 00:00에 없음.
8. 초 경계: `startsAt: 09:00:30` 배너. 09:00:10에 없음 → 09:00:31에 있음(분이 같아도). `endsAt: 12:30:30` 배너도 12:30:31에 빠짐.
9. 입력 집기 순서: 계산 도중(시험 대역의 `findAll`이 두 번째 호출 때 latch로 멈춤) 다른 스레드가 `reload()`로 원장을 갈아끼움 → 계산이 끝난 뒤 다음 `compare()`는 새 원장 결과.
10. 동시 요청: 스레드 8개가 같은 입력으로 동시에 `compare()` → 계산 1회, 모두 같은 참조.
11. 불변(3-5). `NewOfferNotificationService`의 기존 시험 전부 통과.
12. `BannerCatalog.active()`: 1, 3(소진일), 8과 같은 셋.

### 4-1. 계약 시험(응답 본문 불변)

- **고치기 전에 먼저 커밋한다.** 기존 시험용 원장, 배너, 이력 파일과 고정 시각으로 `/api/brands`, `/api/banners`를 MockMvc로 불러 응답 JSON을 `src/test/resources/contracts/brands-response.json`, `banners-response.json`에 적고 그 파일과 비교하는 시험(`BrandsResponseContractTest`)을 넣는다. 고정 시각은 선착순 오픈 전과 후 두 개, 배너가 기간 안인 것과 밖인 것이 섞이는 시각으로 고른다.
- 그 뒤 캐시를 넣은 커밋에서 같은 시험이 통과해야 한다. 같은 요청을 두 번 불러 두 번째(들고 있던 결과)도 파일과 같음을 본다.
- 비교 전 양성 신호: 응답의 브랜드 수가 0이 아니고 배너 수가 0이 아님을 먼저 단언한다(빈 응답끼리 같아서 통과하지 않게).

### 4-2. 응답 시간 재기(PR에 적기)

- 개발 서버에서 고치기 전 판과 뒤 판 각각 `/api/brands`, `/api/banners`를 연속 200회 불러 첫 바이트까지 시간(`curl -w '%{time_starttransfer}'`)의 중앙값과 p95를 적는다. 첫 요청(계산)은 따로 적는다.
- 서버 쪽 계산 시간도 함께: 고치기 전후 `compare()` 한 번의 계산 시간을 시험 로그나 `/actuator` 지표로. 네트워크 왕복이 대부분이면 첫 바이트 시간 차이가 묻힐 수 있어서다.
- 줄어든 시간이 없으면 병합하지 않고 그 수치를 이슈에 남긴다(이슈 끝 조건).

끝 조건: `api/gradlew -p api test` 전체 통과, 4-1 계약 시험이 고치기 전 커밋과 뒤 커밋 둘 다 통과, 4-2 수치가 PR 본문에.

## 5. 번지는 범위 (CHANGE-PROPAGATION)

- 배너 모양 묶음(2번)의 "읽는 쪽" `BannerCatalog`를 건드린다. 파일 형식, 칸, 응답 모양을 바꾸지 않으므로 같은 묶음의 수집기, beggars-ops 검사, 웹 `bannerTag`는 손대지 않는다. 4-1 계약 시험이 응답 모양 불변을 막는다.
- 배너 묶기(`groupFold`) 줄: `active()`의 접는 경로와 `activeMembers()`의 안 접는 경로를 둘 다 같은 시각, 같은 판으로 계산한다(3-3, 3-6). 한쪽만 들고 있게 하면 배너 줄과 오퍼가 서로 다른 시각을 볼 수 있어 둘 다 바꾼다.
- 만료 구간 줄: 거르는 자리(`compare`의 `isExpired`)는 그대로이고 날짜가 바뀌면 다시 계산한다(시험 7).
- 알림 묶음(5번): `NewOfferNotificationService`는 `compare()`의 결과를 읽기만 한다. 결과가 불변이 되는 것 말고는 동작이 같다(시험 11).
- `/api/history`와 `BrandController`의 이력 부분은 다른 이슈가 다룬다. 이 변경은 `BrandController`를 고치지 않는다.

## 6. 하지 않는 것

- `/api/history`, 브랜드별 이력 응답의 캐시.
- HTTP 캐시 머리글(`Cache-Control`, `ETag`). 웹 쪽 동작이 바뀌어 별도 결정이 필요하다.
- `BrandCatalog` 다시 읽기(지금도 기동 때만).
- `warnedCertainty`가 조금씩 쌓이는 문제(주석의 ponytail 그대로).
