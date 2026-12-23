# 개발기록

- **대상:** 팀 저장소 mono(`woowacourse-teams/2026-to-discount`)의 월별 핵심 변경
- **기간:** 2026-07-26부터 2026-12-18까지, 작업일 **139일**
- **규모:** 커밋 **1,981개**(자동 데이터 반영 130개 포함), 병합된 변경 요청(PR) **330개**
- **기준 시점:** 2026-12-18, 기본 브랜치
- **세는 기준:** 한국 시간(KST) 날짜, 병합 커밋을 뺀 커밋 수
- **2026-08-06 이전 커밋:** 수집, API, 웹 세 저장소를 하나로 합칠 때 옮겨 온 이력. 그때는 PR 없이 작업해 대표 커밋으로 연결

| 달 | 작업일 | 커밋 | 병합 PR |
| :--- | ---: | ---: | ---: |
| 2026-07 | 6 | 134 | 0 |
| 2026-08 | 29 | 393 | 10 |
| 2026-09 | 26 | 441 | 9 |
| 2026-10 | 31 | 597 | 124 |
| 2026-11 | 29 | 322 | 154 |
| 2026-12 | 18 | 94 | 33 |
| **합계** | **139** | **1,981** | **330** |

## 용어

- **원장:** 수집기가 관측한 할인을 덧붙이기만 하는 기록. 웹이 보여 주는 값의 출처
- **오퍼:** 한 브랜드가 한 배달앱에서 주는 할인 하나
- **두 안 비교 시험(A/B):** 방문자를 나눠 두 화면을 보이고 행동을 견주는 실험
- **설계 결정 기록(ADR):** 결정과 이유를 번호로 남긴 문서

## 2026-07: 첫 설계와 비교 화면

- **수집 범위:** 앱마다 할인 모음 페이지 하나만 읽는 1차 설계 작성 ([`6caa816`](https://github.com/woowacourse-teams/2026-to-discount/commit/6caa81673e62481ef9dbf626130036b8661ce88e))
- **수집 방식:** 캡처 기기를 에뮬레이터에서 실기로 바꾸고, 앱 내부 API는 쓰지 않기로 결정 ([`1a03563`](https://github.com/woowacourse-teams/2026-to-discount/commit/1a03563f38272fd801d91693cc0d469fa572bf51))
- **첫 비교 화면:** 원장에서 뽑은 할인 파일을 스프링 API가 읽고 React 화면이 앱별 할인을 견주는 구조 완성 ([`027ece4`](https://github.com/woowacourse-teams/2026-to-discount/commit/027ece424447076859e47139b2b85d76964a66d8), [`0c993c3`](https://github.com/woowacourse-teams/2026-to-discount/commit/0c993c31344938519ea90165be6f60cbf4b7b8f2))
- **브랜드 정보:** 브랜드 하나를 더할 때 네 곳을 고치던 구조를 파일 한 곳으로 모음 ([`b58f990`](https://github.com/woowacourse-teams/2026-to-discount/commit/b58f9909391de5043f02d9aefff2299d7e8104b3))
- **공개 원칙:** 앱 화면 캡처 공개를 중단하고, 공개된 정당한 경로로만 수집하는 원칙을 ADR-015로 기록 ([`6f84e34`](https://github.com/woowacourse-teams/2026-to-discount/commit/6f84e34d14ab706a49a39fcb7ffaf7750a21a502))
- **방문 계측:** 자체 서버에 익명 방문 이벤트를 모으는 기능과 화면 아래 고지 추가 ([`8f46a75`](https://github.com/woowacourse-teams/2026-to-discount/commit/8f46a75566ada0c262324e6e9e04cfb2e8232ae7))

## 2026-08: 저장소 통합과 검색 유입

- **재적재 장애:** 할인 파일에 새 필드가 생길 때마다 API 재적재가 500으로 실패하던 문제를, 모르는 필드는 무시하게 고침 ([`61c35be`](https://github.com/woowacourse-teams/2026-to-discount/commit/61c35be4e9eac7c20ec7d9165f253e764344d2c8))
- **저장소 통합:** 나뉘어 있던 세 저장소를 하나로 합치고 push 자동 배포를 켬 ([`99339db`](https://github.com/woowacourse-teams/2026-to-discount/commit/99339dbb40c050ecb402bbc1ebdb9c02a6ceac3a), [`bb6b63c`](https://github.com/woowacourse-teams/2026-to-discount/commit/bb6b63c790e85e04f9e74bcdae0ffc81629dc43d))
- **구조 문서:** 프로젝트 구조 문서를 코드에서 만들고 CI가 차이를 검사 ([#2](https://github.com/woowacourse-teams/2026-to-discount/pull/2))
- **분석 이벤트:** 이벤트를 서버 원장과 PostHog(사용자 행동 분석 도구)에 함께 기록 ([#4](https://github.com/woowacourse-teams/2026-to-discount/pull/4), [#12](https://github.com/woowacourse-teams/2026-to-discount/pull/12))
- **배너 파일 장애:** 콤마 하나가 빠져 API 전체가 502로 멈춘 뒤, 배너 파일이 깨져도 API가 뜨게 고침 ([`84cb3f2`](https://github.com/woowacourse-teams/2026-to-discount/commit/84cb3f299b5b4e5128f9449b2247f30109efda5d))
- **검색 유입:** 브랜드별 정적 페이지 110장을 사이트맵에 올림 ([`b0f4e5c`](https://github.com/woowacourse-teams/2026-to-discount/commit/b0f4e5c7ffe72f63faed39cc5d059b67b3912e89))
- **브랜드 찾기:** 초성과 두벌식 변환을 지원하는 브랜드 검색어 자동완성 추가 ([#17](https://github.com/woowacourse-teams/2026-to-discount/pull/17))

## 2026-09: 알림과 배너 모델

- **배포 서비스 한도:** Vercel(웹 배포 서비스) 요청 수가 30일 한도의 75%에 닿아 캐시와 이미지 전달을 고치고, API를 직접 부르는 구조로 되돌림 ([`2776272`](https://github.com/woowacourse-teams/2026-to-discount/commit/277627235acc17bbd23181ddf2193d088d09266f), [`25a0e1d`](https://github.com/woowacourse-teams/2026-to-discount/commit/25a0e1d193160f21118e78e7444ee28bf7ba9bfa))
- **첫 화면 실험 종료:** 필터를 하단 시트로 옮긴 안과 견준 시험을 끝내고 기존 상단 바로 통일 ([`1e9a40f`](https://github.com/woowacourse-teams/2026-to-discount/commit/1e9a40fc1a915ca3dc027dcebb3eadf3d633e56e))
- **정렬과 필터:** 이벤트 원장으로 계산한 인기순 정렬과 최신순, 5,000원 이상 필터 추가 ([`36e0bd7`](https://github.com/woowacourse-teams/2026-to-discount/commit/36e0bd735148ca34bed3a52fa438c13015c1c662), [`13ae300`](https://github.com/woowacourse-teams/2026-to-discount/commit/13ae3001c611cfe44d6c32c1e4b6024b96c9831b))
- **웹 푸시 알림:** 중요 배너를 알리는 발송, 구독, 수신 기능 추가 ([#36](https://github.com/woowacourse-teams/2026-to-discount/pull/36), [#37](https://github.com/woowacourse-teams/2026-to-discount/pull/37))
- **배너 모델 재설계:** 배너 한 건을 브랜드 하나로 고정하고, 한 칸이 겸하던 확실성, 종류, 합산 방식, 출처를 나눔 ([`baf159f`](https://github.com/woowacourse-teams/2026-to-discount/commit/baf159fd503f6c6bb1d103cbf78a3c4f6691e942))
- **브랜드 숨기기:** 보고 싶지 않은 브랜드를 숨기는 기능 추가. 숨긴 목록은 브라우저에만 저장 ([`1b2da36`](https://github.com/woowacourse-teams/2026-to-discount/commit/1b2da369d21871e14d7e26d1504043f1594e780d))
- **공개 정본:** 이 저장소를 공개 정본으로 정하고(ADR-002) 수집기 사본 제거 ([`d789e3d`](https://github.com/woowacourse-teams/2026-to-discount/commit/d789e3d3820dd3aee74f8d9073bff241b594bcf3), [`a080806`](https://github.com/woowacourse-teams/2026-to-discount/commit/a0808061b15a825ac3a923aee696d839bbdaa0ca))

## 2026-10: 쿠폰 카드와 무중단 배포

- **서버 렌더링:** 홈 첫 화면을 서버가 그리게 바꾸고 감수한 점을 ADR-003으로 기록 ([`6d768d0`](https://github.com/woowacourse-teams/2026-to-discount/commit/6d768d01232c6ea4aea9d5dc397f5599d276b5e6), [`1c312e6`](https://github.com/woowacourse-teams/2026-to-discount/commit/1c312e63499134675c05c9adc02603ab03d7d945))
- **쿠폰 카드 실험:** 기존 카드와 쿠폰 카드를 반반 비교한 뒤 쿠폰 카드로 통일. 2026-10-08 중간 집계에서 전환 차이는 판정 불가 ([#97](https://github.com/woowacourse-teams/2026-to-discount/pull/97), [#100](https://github.com/woowacourse-teams/2026-to-discount/pull/100))
- **할인 이력:** 신규 할인을 과거 이력으로 판정하고 브랜드별 할인 그래프 추가 ([`2904c5f`](https://github.com/woowacourse-teams/2026-to-discount/commit/2904c5f39752645e68a7dce510f6ac4339077c87), [`dfc59a9`](https://github.com/woowacourse-teams/2026-to-discount/commit/dfc59a9776924673c3b65522291d0bfbef5d176a))
- **제보와 공유:** 잘못된 정보 제보, 오퍼별 공유와 짧은 링크 추가 ([#110](https://github.com/woowacourse-teams/2026-to-discount/pull/110), [#206](https://github.com/woowacourse-teams/2026-to-discount/pull/206))
- **이벤트 원장 읽기:** 로그 전체를 읽어 API가 1.9초까지 느려지던 문제를 새 줄만 읽게 고치고, 요약 스냅샷으로 시작할 때의 전체 재읽기도 없앰 ([`a6629aa`](https://github.com/woowacourse-teams/2026-to-discount/commit/a6629aab04f2f701fdb18a18cb1c4fa80cf69767), [#89](https://github.com/woowacourse-teams/2026-to-discount/pull/89))
- **무중단 배포:** 배포마다 약 5초 끊기던 API를 임시 인스턴스와 교대하는 방식으로 바꿈. 배포와 되돌림 시험에서 1초 간격 조회 462건 중 실패 0건 ([#188](https://github.com/woowacourse-teams/2026-to-discount/pull/188))
- **개발 워크플로:** 이슈에서 설계, 구현, 리뷰, 병합까지 잇는 자동화 추가 ([#120](https://github.com/woowacourse-teams/2026-to-discount/pull/120), [#127](https://github.com/woowacourse-teams/2026-to-discount/pull/127))

## 2026-11: 카드 개편과 할인 통계

- **홈 카드 실험:** 새 카드 시안으로 통일. 새 카드가 낫다는 근거는 없어 가설 기각 ([#297](https://github.com/woowacourse-teams/2026-to-discount/pull/297), [#429](https://github.com/woowacourse-teams/2026-to-discount/pull/429))
- **사용자 설문:** 재방문 사용자 대상 제품 시장 적합성(PMF) 설문과 노출 위치 실험 시작 ([#321](https://github.com/woowacourse-teams/2026-to-discount/pull/321), [#347](https://github.com/woowacourse-teams/2026-to-discount/pull/347))
- **서비스 소개:** 이름을 SaveEats로 통일하고 소개 페이지를 실제 화면 시연 6장으로 개편 ([#359](https://github.com/woowacourse-teams/2026-to-discount/pull/359), [#361](https://github.com/woowacourse-teams/2026-to-discount/pull/361))
- **제보 답변:** 내 제보의 처리 상태와 운영자 답변을 제보 화면에 표시 ([#396](https://github.com/woowacourse-teams/2026-to-discount/pull/396), [#486](https://github.com/woowacourse-teams/2026-to-discount/pull/486))
- **할인 통계:** 할인 통계 페이지와 공개 API를 만들고 할인 기록을 앱별로 나눔 ([#407](https://github.com/woowacourse-teams/2026-to-discount/pull/407), [#418](https://github.com/woowacourse-teams/2026-to-discount/pull/418))
- **주간 링크 만료:** 쿠팡이츠 공유 링크가 월요일에 지난주 화면으로 열려 수집 실패. 링크 검사와 교체 스크립트를 넣었지만 2026-11-30에도 같은 실패 발생 ([#226](https://github.com/woowacourse-teams/2026-to-discount/pull/226), [#266](https://github.com/woowacourse-teams/2026-to-discount/pull/266))
- **API 점검:** 공개 분석 경로의 순위 부풀리기와 큰 본문을 막고, 깨진 줄이 있어도 이전 상태를 지키게 고침 ([#454](https://github.com/woowacourse-teams/2026-to-discount/pull/454), [#463](https://github.com/woowacourse-teams/2026-to-discount/pull/463))

## 2026-12: 측정 기준과 배너 효과

- **배너 효과 실험:** 방문자 10%에게 배너를 보이지 않는 비노출군 추가. 기준 시점까지 결과 정리 전 ([#503](https://github.com/woowacourse-teams/2026-to-discount/pull/503))
- **할인 통계 이전:** 웹의 할인 통계 화면을 지우고 운영 콘솔로 옮기기로 결정 ([#506](https://github.com/woowacourse-teams/2026-to-discount/pull/506))
- **지표 기준 통일:** 방문자 제외 규칙과 재방문 정의를 각각 함수 하나로 모음 ([#511](https://github.com/woowacourse-teams/2026-to-discount/pull/511), [#513](https://github.com/woowacourse-teams/2026-to-discount/pull/513))
- **주간 지표 오류:** 옛 원장 사본으로 주간 문서를 만들던 문제를 고치고 2026-10-19부터 2026-11-09까지의 문서를 다시 만듦 ([#491](https://github.com/woowacourse-teams/2026-to-discount/pull/491))
- **선착순 표시:** 오픈 전 선착순이 같은 앱의 상시 할인을 가리던 문제를 둘 다 남기게 고침 ([#500](https://github.com/woowacourse-teams/2026-to-discount/pull/500))
- **할인 기록 요청:** 브랜드마다 따로 받던 1달 할인 기록을 전 브랜드 묶음 한 번으로 줄임 ([#519](https://github.com/woowacourse-teams/2026-to-discount/pull/519))
