# ADR-001. export.json을 classpath 리소스가 아니라 외부 파일로

- 날짜: 2026-07-28
- 찾는 말: discount.export-path, classpath, 외부 파일, jar, 빈 배열, /api/reload, 데이터 경로, file:
- 상태: 확정

## 전제

`ExportDataLoader`는 `discount.export-path`(기본값 `classpath:data/export.json`)로 지정한 Spring `Resource`를 읽는다. `POST /api/reload`는 이 Resource를 다시 읽을 뿐이다.

로컬 개발에서는 문제가 없었다. `export.json`을 `src/main/resources/data/`에 복사해두고 `gradlew bootRun`을 돌리면 Gradle이 리소스를 새로 컴파일해 넣는다.

배포(OCI, systemd)에서는 문제가 됐다. `export.json`은 `.gitignore`돼 있어서 서버가 git으로 받은 소스에는 애초에 없다. jar는 이미 빌드돼 있고, classpath 리소스는 빌드 시점에 jar 안에 박힌다. 서버 디스크에 파일을 나중에 놓아도 이미 실행 중인 JVM의 classpath에는 안 잡힌다. `/api/reload`를 눌러도 빈 배열만 나왔다. `exportResource.exists()`가 false라 조용히 빈 캐시로 넘어가는 경로라 에러도 안 났고, 그래서 원인 특정이 늦어졌다.

## 결정

`discount.export-path`를 서버에서는 `file:` 절대경로로 오버라이드한다. 코드 변경은 없다. Spring의 relaxed binding으로 환경변수 `DISCOUNT_EXPORT_PATH`가 `discount.export-path`에 그대로 매핑된다.

systemd 유닛(`<서버>/systemd/delivery-discount-api.service`)에 추가:

```
Environment="DISCOUNT_EXPORT_PATH=file:<서버>/delivery-discount-api/data/export.json"
```

데이터는 jar와 git 트리 밖의 `<서버>/delivery-discount-api/data/`에 둔다.

### 데이터 갱신 절차 (서버)

재빌드, 재배포 없이:

```bash
scp export.json <서버>:<서버>/delivery-discount-api/data/export.json
curl -X POST https://bebeggars.duckdns.org/api/reload
```

## 근거

- `/api/reload`가 원래 의도한 대로(재배포 없이 데이터만 갱신) 동작하려면 Resource가 실행 중에도 바뀔 수 있어야 한다. classpath 리소스는 그 전제를 못 채운다.
- 로컬 기본값(`classpath:...`)은 그대로 둔다. 로컬 워크플로는 이미 잘 동작하고, 바꾸면 README의 기존 절차와 어긋난다. 서버만 환경변수로 오버라이드하면 코드 한 줄도 안 건드리고 해결된다.

## 결과

- 서버의 `data/export.json`은 git으로 안 남는다. 갱신 이력을 보려면 서버에 직접 들어가거나 갱신할 때마다 커밋해둘 별도 습관이 필요하다. tracker 레포의 `data/log.jsonl`이 원장이므로 치명적이지는 않다.
- 2026-12-31: API는 `file:`로 지정한 export.json을 읽을 때마다 같은 폴더에 사본(`export.json.last-good`)을 남긴다. 목록이 비어 있으면 사본을 바꾸지 않는다.
  - 시작할 때 export.json을 읽지 못하면 사본으로 시작하고 오류 로그를 남긴다. 파일을 고친 뒤 `POST /api/reload`를 부르면 새 목록으로 바뀐다.
  - 사본도 읽지 못하면 전처럼 시작을 멈춘다. 빈 목록으로 뜨면 할인이 하나도 없는 화면이 정상처럼 보이기 때문이다.
  - 실행 중 `/api/reload`가 실패할 때의 동작은 그대로다. 500을 내고 읽어 둔 목록을 유지한다.
