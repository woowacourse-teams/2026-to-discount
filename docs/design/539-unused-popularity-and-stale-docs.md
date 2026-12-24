# #539 안 쓰는 인기 집계 삭제와 낡은 문서 고침

결론: `PopularityIndex`에서 운영이 부르지 않는 브랜드별 조회 넷(`scoreOf`, `todayOf`, `yesterdayOf`, `previousOf`)과 그 조회만 쓰는 상태를 지우고, 시험을 `liveCounts`로 옮긴다. 세는 방법과 인기순 응답은 바꾸지 않는다. 인기 "사람 수"의 뜻, 배너 알림, 무중단 배포, 부하 시험, tracker 시험 안내를 실제 동작에 맞춰 문서와 주석에서 고친다. 배너 푸시 코드는 지우지 않는다(사용자 2026-12-24).

## 1. 조사한 사실 (2026-12-24 main `d9a14807`)

- 운영에서 `PopularityIndex`를 부르는 자리는 `BrandComparisonService.java:299`의 `liveCounts` 하나다. 네 조회는 시험 셋(`PopularityIndexTest`, `AuditAnalyticsTest:90`, `EventLogSnapshotTest:72`)만 부른다.
- `scores()`(공개 메서드)도 저장소 안에서 부르는 곳을 구현 때 다시 찾는다. 없으면 같이 지운다.
- 사람 키는 `ip:<ipHash>`이고, 원장의 `ipHash`는 날마다 바뀌는 값이다(이슈 배경). 7일 창 `Set`은 날마다 다른 키를 따로 넣으므로 매일 누른 한 사람이 최대 7명으로 든다. 클래스 주석 27행("한 사람이 여러 번 눌러도 1")은 24시간 창 안에서만 맞다.
- `BannerNotificationService`의 클래스 주석은 이미 "배너 reload는 보내지 않는다"라고 적었다. `onReload`는 `PushStateStore.observe`로 상태만 적는다. 그런데 `api/README.md` 66행("배너 알림"), 286~288행(11시 요약, 즉시 발송)과 `docs/CHANGE-PROPAGATION.md` 5절 "보내는 쪽"은 배너 알림을 보낸다고 적었다.
- `api/deploy/prod/README.md` 제목이 "운영 API 무중단 배포"이고 `api/load-tests/`(k6 `read-api.js` 등)가 있다. 그런데 `docs/DEV-ENVIRONMENT.md` 105~117행, `docs/CAPABILITIES.md` 198·200행은 둘 다 없다고 적었다.
- `ONBOARDING.md` 55~68행은 `cd tracker && python -m pytest -q`를 안내하지만 mono는 tracker 코드를 싣지 않는다(ADR-002, `mono/tracker/`는 README뿐, `docs/CHANGE-PROPAGATION.md` 187행).

## 2. 번지는 범위 (`docs/CHANGE-PROPAGATION.md`)

- **5절 알림 묶음**: "보내는 쪽" 칸을 고친다. 묶음의 다른 자리(tracker `carry_over_open_banners`, beggars-ops `check_notification_fields`)는 이번에 넣지 않는다. 배너 `notify` 칸과 창 검사는 그대로 쓰이고, 서버가 그 칸을 읽어 상태만 적는 동작도 바뀌지 않기 때문이다. 문서 칸 하나가 실제와 맞춰질 뿐 계약은 그대로다.
- 인기 집계는 묶음 표에 없다. 응답 모양(`BrandComparisonService`가 `liveCounts` 결과로 채우는 칸)이 바뀌지 않으므로 웹은 고치지 않는다.

## 3. 할 일

### 3-1. `PopularityIndex` (api)

- 지운다: `scoreOf`, `todayOf`, `yesterdayOf`, `previousOf`, 그리고 그 넷만 읽는 필드 `scores`, `today`, `yesterday`, `previous`와 `reload()` 안의 `week`, `day`, `prev` 계산, `counts()`. `scores()`는 1절 확인 결과에 따른다.
- 남긴다: `byOffer` 네 칸 계산(순서: 이번 주, 오늘, 그 전 24시간, 직전 갱신의 오늘)과 `first ? dayO : beforeO` 규칙. `liveCounts` 결과는 바이트 단위로 같아야 한다.
- 스냅샷 버전(`EventLogSnapshot(..., "popularity", 4)`)은 올리지 않는다. 저장 모양(`clicks`)이 그대로다.
- 클래스 주석 27행을 "브랜드별로 사람 수를 센다. 24시간 창은 한 사람이 여러 번 눌러도 1이다. 7일 창은 날짜별 사람 수의 합에 가깝다. 사람 키(`ipHash`)가 날마다 바뀌어 매일 누른 한 사람이 최대 7로 든다. 세는 방법을 바꾸면 순위가 바뀌어 그대로 둔다(#539)."의 뜻으로 고친다. `docs/ANALYTICS.md` "사람 수로 세라"를 가리키는 문장은 7일 창에 대한 단서를 붙인다.
- `liveCounts` Javadoc에도 같은 단서를 한 줄 둔다.

### 3-2. 시험 옮기기

- `PopularityIndexTest`: 네 조회를 `liveCounts(brand, live)`로 바꾼다. 금액 없는 누름(`ev`)은 열쇠가 `ANY`라 `live`가 빈 집합이어도 센다. 단언 값은 지금과 같게 둔다(`[0]`=이번 주, `[1]`=오늘, `[2]`=그 전 24시간, `[3]`=직전 갱신).
  - 예: `todayOf("bhc")==2` → `liveCounts("bhc", Set.of())[1]==2`, `scoreOf("BBQ")==2` → `[0]==2`, `previousOf` → `[3]`.
  - `liveCountsSkipClicksOnOffersNoLongerShown`의 `todayOf("교촌치킨")==4`는 걸린 오퍼 열쇠 셋을 모두 넣은 `liveCounts(...)[1]==4`로 바꾼다.
- 새 시험 하나: 사람 키가 날마다 다른 한 방문자(`ipHash` d1, d2, d3를 사흘에 걸쳐)가 같은 브랜드를 누르면 `[0]==3`, `[1]==1`. 주석에 적은 "날짜별 사람 수의 합"을 시험으로 박는다(AGENTS.md 3).
- `AuditAnalyticsTest:90`, `EventLogSnapshotTest:72`도 `liveCounts`로 바꾼다. `EventLogSnapshotTest`는 `[1]`, `[2]`를 모은 목록을 비교한다.
- `BrandComparisonServiceTest`의 인기순 시험은 고치지 않는다. 그대로 통과하는 것이 "인기순 응답이 전과 같다"의 증거다.

### 3-3. 배너 푸시 (api, 코드 삭제 없음)

- `BannerNotificationService` 클래스 주석에 "지금 사용자에게 보내지 않는다. 배너 reload 때 `notify`, `notifyImmediately` 상태만 적는다. 지우지 않는 이유: 사용자 결정 2026-12-24(#539)"를 더한다. `ReloadResult`의 `immediateAllowed`, `immediateSent`가 늘 `false`, `0`이라는 것도 적는다.
- `PushStateStore`의 배너 상태 부분(`observe`와 배너 상태 칸)에도 같은 뜻의 주석을 단다.
- `api/README.md` 66행: `(새 오퍼 알림. 배너 상태는 적기만 함)`의 뜻으로, 286~288행: "새 오퍼를 하루 한 건 보낸다(`NewOfferNotificationService`). 배너의 `notify`, `notifyImmediately`는 상태 파일에 적기만 하고 보내지 않는다"로 고친다. 하루 한 건의 시각과 조건은 `NewOfferNotificationService`를 읽고 그대로 적는다. 추측해 적지 않는다.
- `docs/CHANGE-PROPAGATION.md` 5절 "보내는 쪽" 칸: `api/.../push/NewOfferNotificationService.java`(새 오퍼 하루 한 건). 배너 쪽은 `BannerNotificationService`가 상태만 적는다고 한 줄을 더한다.

### 3-4. 문서

- `docs/DEV-ENVIRONMENT.md` "부하 테스트와 서버 튜닝", "무중단 배포" 절: "지금 안 하는가"를 지금 있는 것으로 바꾸고 `api/load-tests/README.md`, `api/deploy/prod/README.md`를 가리킨다. 방식과 수치는 그 두 문서에서만 옮긴다.
- `docs/CAPABILITIES.md` 198·200행: "안 하는 것" 표에서 두 줄을 빼고, 있는 것 쪽에 같은 두 문서 링크로 둔다. 표 구조는 구현 때 파일을 읽고 맞춘다.
- `ONBOARDING.md` 3절과 "테스트" 절: tracker 시험 안내를 지우고 "tracker는 별도 저장소다(ADR-002)"로 바꾼다. 같은 블록의 `75 passed` 같은 고정 숫자도 지금 값과 다르면 숫자를 빼고 명령만 둔다.
- 구조 문서 검사(`scripts/githooks`)가 요구하면 `docs/PROJECT-STRUCTURE.md`를 다시 만든다.

## 4. 끝 조건과 확인

- `scoreOf|todayOf|yesterdayOf|previousOf`를 `mono/` 밖 저장소에서 찾으면 0건(설계 문서와 이슈 기록 제외).
- `cd api && ./gradlew test` 전부 통과. 그중 `BrandComparisonServiceTest` 인기순 시험은 고치지 않은 채로 통과.
- 날마다 바뀌는 사람 키 시험이 `[0]==3`, `[1]==1`로 통과.
- 응답 동일성의 양성 신호: 지우기 전 `liveCounts` 값을 고정한 기존 시험이 그대로 통과한다. 시험이 실제로 `liveCounts`를 부르는지 한 단언을 일부러 틀려 실패를 본 뒤 되돌린다(관측했다는 증거).

## 5. 하지 않는 것

- 7일 창 세는 방법 바꾸기(순위가 바뀐다). 바꾸려면 새 이슈.
- 배너 푸시 코드와 `push-state.json` 모양 삭제.
- 웹 수정.

## 변경 이력

- 2026-12-24 구현: 설계와 달라진 결정 댓글은 없었다. `scores()`는 저장소 안에서 `EventLogSnapshotTest`만 불러 같이 지웠고, 그 시험은 브랜드별 `liveCounts`의 `[0]`~`[2]` 목록을 비교하도록 바꿨다. `docs/ANALYTICS.md`의 "사람 수로 세라"에 7일 창 단서를 붙였다.
- 2026-12-24 리뷰 반영: 사람 키는 날짜뿐 아니라 서버를 띄울 때마다(`ClientFingerprint` 솔트) 바뀐다. 주석과 `docs/ANALYTICS.md`에서 "24시간 창은 1", "최대 7"을 고치고 자정을 걸친 24시간 창 시험을 더했다. `banners.yml`의 `notifyImmediately` 주석과 `docs/CHANGE-PROPAGATION.md` 5절 규칙("창 숫자는 서버 한 곳")도 서버가 배너 알림을 보내지 않는 실제에 맞췄다.
