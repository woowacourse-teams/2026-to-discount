# 582 전체 이력 응답을 (이력 참조, 날짜, range)마다 한 번만 계산한다

이슈: [#582](https://github.com/woowacourse-teams/2026-to-discount/issues/582)

## 결정

1. `com.discounttracker.history.HistoryBundles`(새 `@Component`)가 `/api/history` 묶음을 들고 있는다.
   - 열쇠: `HistoryRepository.current()`가 돌려준 `OfferHistory` 참조(`==`로 비교), `LocalDate.now(clock)`, `range`.
   - 값: 지금 `allHistory`가 만드는 것과 같은 `TreeMap<String, HistoryResponse>`를 `Collections.unmodifiableMap`으로 감싼 것.
   - 모양: `volatile Snapshot(OfferHistory history, LocalDate today, ConcurrentHashMap<String, Map<String, HistoryResponse>> byRange)`. 참조나 날짜가 다르면 새 `Snapshot`으로 갈아 끼워 옛 묶음 셋을 한꺼번에 버린다. `InsightService.insight()`의 `Cached`와 같은 판정이다.
   - 갈아 끼우기는 `synchronized`로 한 번만 한다. 그 안에서 다시 읽어 이미 바뀌었으면 그대로 쓴다.
2. 한 번만 계산: `byRange.computeIfAbsent(range, …)`로 만든다. 같은 `range`로 동시에 들어온 요청은 앞 계산을 기다린다. 다른 `range`끼리는 서로 막지 않는다.
3. `range` 검사는 열쇠에 넣기 전에 `HistoryResponse.from(range, today)`로 한다. 모르는 값은 `IllegalArgumentException` → 지금처럼 400. 그래서 `byRange`에는 `1m`, `3m`, `all` 셋만 들어간다.
4. `/api/brands/{brand}/history`는 `HistoryBundles.get(range)`에서 `brand`로 꺼낸다.
   - 묶음에 없는 이름(모르는 브랜드)은 저장하지 않고 지금처럼 `HistoryResponse.of(h, brand, range, today)`로 그 자리에서 만든다. 응답(빈 곡선, 200)은 지금과 같다. 주소로 메모리가 늘지 않는다.
   - 묶음 키는 `h.brands()`이고 지금 브랜드별 응답도 같은 `OfferHistory`로 만드니, 아는 브랜드의 값은 같다.
5. 컨트롤러는 계산하지 않는다. `BrandController`가 `HistoryRepository` 대신 `HistoryBundles`를 받는다(`/reload`는 계속 `HistoryRepository.reload()`를 부르므로 둘 다 받는다).
6. 직렬화 본문과 ETag 저장(이슈 할 일 2)은 이번에 하지 않는다. 1~4를 넣은 뒤 개발 서버에서 304 시간을 재어 PR에 적는다. 남는 시간이 크면(예: 304가 50ms를 넘으면) 후속 이슈로 올린다. `ShallowEtagHeaderFilter`를 건드리면 `WebConfig`의 Cache-Control 순서 문제(2026-12-11)를 다시 열게 되어 따로 다룬다.

외부 캐시와 새 의존성은 넣지 않는다.

## 변경 전파

`docs/CHANGE-PROPAGATION.md`에 이력 응답이나 서버 메모리 캐시를 묶는 절은 없다. 따로 맞출 짝은 없다.

- 웹: 응답 모양이 같아 바꿀 것 없음.
- 같은 모양의 캐시 `InsightService`: 이번에 합치지 않는다. 열쇠가 다르다(원장 참조 포함).
- `/api/reload`: `HistoryRepository`가 새 `OfferHistory`를 만들어 참조가 바뀌므로 따로 비우는 호출이 필요 없다. 읽기에 실패하면 옛 참조를 유지하므로 옛 묶음도 그대로 쓴다(맞는 동작).

## 시험

`HistoryBundlesTest`(새 파일). 계산 횟수는 `HistoryResponse.of`를 세는 대신, 계산 함수를 생성자 인자로 받는 package-private 생성자로 센다(운영 생성자는 `HistoryResponse::of`를 넘긴다).

- 같은 이력과 날짜로 `get("1m")`을 두 번 부르면 계산은 한 번이고 같은 객체를 돌려준다.
- `range`가 다르면 따로 계산하고, 각각 한 번씩이다.
- 임시 파일을 읽는 `HistoryRepository`에서 파일을 바꾸고 `reload()`하면 새 값이 나온다(새 브랜드가 묶음에 생김). `HistoryRepository.of`는 이력을 바꿀 길이 없어 쓰지 않는다. 운영 코드에 테스트용 setter를 더하지 않는다.
- 가변 `Clock`(테스트 안 작은 클래스)으로 날짜를 하루 넘기면 다시 계산하고, `1m` 시작일이 하루 밀린다.
- 모르는 `range`는 `IllegalArgumentException`이고 `byRange`에 아무것도 남지 않는다.
- 동시성: 스레드 8개가 같은 `range`를 `CountDownLatch`로 함께 부르면 계산은 한 번.
- 모르는 브랜드: 묶음 크기가 그대로이고 빈 곡선이 나온다.

계약 시험(`BrandControllerTest` 또는 새 시험):

- 같은 고정 이력과 시계로, 고치기 전 방식(`h.brands()`마다 `HistoryResponse.of`)으로 만든 맵과 `/api/history?range=1m|3m|all` 본문을 Jackson으로 직렬화해 문자열이 같은지 본다. 브랜드 하나의 `/api/brands/{brand}/history`도 같게 본다.
- 기존 `cacheHeadersAndConditionalGet`(400, ETag, 304)은 그대로 초록이어야 한다.

## 잴 것(PR에 적음)

개발 서버에서 고치기 전과 뒤에 같은 방법으로 잰다. 운영 주소에는 하지 않는다.

- `curl -s -o /dev/null -w '%{http_code} %{time_starttransfer}\n'`로 한 연결 4번씩.
- 대상: `/api/history?range=1m` 200, 같은 주소 `If-None-Match` 304, `/api/history?range=all` 200, 비교용 `/api/brands` 200.
- 첫 요청(계산)과 나머지(저장분)를 나눠 적는다.

## 하지 않는 것

- 직렬화 본문, ETag 저장(결정 6, 재고 나서 후속).
- `bestSeries`가 이력 첫날부터 훑는 것 자체의 최적화. 캐시 뒤에는 날짜와 reload마다 한 번이라 이번 범위 밖이다.
- 외부 캐시, 새 의존성.
