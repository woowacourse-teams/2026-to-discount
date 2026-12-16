# 522. 앱 비교 분모에서 랜덤 쿠폰 쌍 제외

이슈: https://github.com/woowacourse-teams/2026-to-discount/issues/522

## 개요

`HistoryRepository.reload`가 history 행의 `certainty`를 `BrandDay`에 싣고, `InsightService.compare`가 그 값이 `random`인 쌍을 그날 앱 비교 후보에서 뺌. `unknown`과 값 없음(`null`)은 지금처럼 셈.

## 변경 전파

- `docs/CHANGE-PROPAGATION.md` 1번 묶음(확실성 판정)과 이름만 겹침. 이번 변경은 history 행의 쌍 단위 값만 읽고, `OfferComparison`·`web/src/filters.js`·`certainty-cases.json` 판정은 건드리지 않음. 그래서 묶음의 나머지를 넣지 않음.
- 배포 순서(8번): 서버만 바뀌고 응답 모양(`compare.withCarried`, `compare.observedOnly`)은 같음. 웹 변경 없음.
- 반대편(tracker)은 이미 칸을 실음(nn98/delivery-discount-tracker#855). 칸이 없는 옛 파일은 `null`로 읽어 이전과 같은 결과.

## 설계

### 1. `BrandDay`

- 레코드 끝에 `String certainty` 추가. 문자열 그대로 둠. history 어휘에 `unknown`이 있어 `offer.Certainty` enum(`unknown` 없음)으로 바꾸면 값을 잃거나 `exact`로 떨어질 위험.
- `public boolean random()` = `"random".equals(certainty)`. 대소문자·별칭 변환 없음.
- 기존 6인자 생성자를 남겨 `certainty = null`로 위임. 테스트 5개 파일의 호출부를 안 고쳐도 됨.

### 2. `HistoryRepository.reload`

- `n.path("certainty").asString(null)`을 새 인자로 넘김. 칸이 없거나 `null`이면 `null`.
- 모르는 값(예: 오타)은 그대로 담고, `random`이 아니므로 분모에 셈. 지금 동작과 같은 쪽으로 떨어짐.

### 3. `InsightService`

- `Series`에 `boolean[] random` 추가.
- `series()`에서 행이 있는 날은 `random[i] = r.random()`. 이어 쓴 날(행 없음 또는 값을 못 믿는 날)은 값을 가져온 마지막 관측 행의 `random`을 같이 이어 씀. 랜덤 금액을 이어 쓴 값은 여전히 랜덤 금액이라서.
  - 단, 행이 `unknown` 상태인 날은 이미 `compare`에서 빠지므로 결과에 영향 없음.
- `compare()`의 후보 필터를 `s.on(d) && !s.unknown[d] && !s.random[d]`로 바꿈. 랜덤 쌍을 빼고 남은 앱이 2개 미만이면 그날 그 브랜드는 분모에서 빠짐(이슈 끝 조건 "분모가 줄어듦").
- `compare()` 주석의 `ponytail:` 줄을 지우고 "랜덤 쿠폰만 있는 쌍(certainty=random)은 뺀다. unknown·값 없음은 센다"로 바꿈.
- 다른 집계(today, trend, heatmap, movers, changes)는 바꾸지 않음. 이슈 범위가 앱 비교뿐.

## 테스트 (`InsightServiceTest`, `HistoryRepositoryTest`)

1. `random` 제외: 같은 날 같은 브랜드 세 앱 중 하나가 `random`이고 최고액 → 그 앱 승리가 안 셈, 나머지 두 앱으로 비교. 두 앱뿐이면 `n`이 1 줄어듦.
2. `unknown` 포함: certainty `unknown` 행은 지금처럼 분모와 승리에 셈.
3. 값 없음 포함: certainty 없는 옛 행으로 만든 결과가 바뀌기 전 기대값과 같음.
4. 이어 쓴 랜덤: `random` 관측 다음 날 행이 없으면 그날도 빠짐.
5. `HistoryRepositoryTest`: JSON 행의 `"certainty":"random"`이 `BrandDay.certainty()`로 읽히고, 칸이 없으면 `null`임(양성 신호 + 부재 둘 다 단언).

## 하지 않는 것

- `Certainty` enum, 확실성 판정 본체, 웹 변경.
- `capped`, `menuOnly`, `percent` 쌍 제외. 이슈가 정한 범위는 `random`만.
