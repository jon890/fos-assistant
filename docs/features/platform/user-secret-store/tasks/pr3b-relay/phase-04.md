# Phase 04. 원격 연결 다시 옮기기, 기동 로그, 문서

**Execution profile**: standard

## 목표

`.env` 사본이 남은 원격 연결을 옮기기가 다시 뽑아 `relay_tools` 를 쓰고 원격 바인딩을 중계 정의로 바꾸게 한다. 기동할 때마다 남은 대상 수를 로그에 남겨 PR3c 의 "남은 대상 0" 확인에 쓰게 한다. 문서를 구현에 맞춘다.

**범위 외**: 대시보드의 옛 읽기 지우기(PR3c).

## 컨텍스트

**요구사항**: REQ5, REQ8

**근거 문서**: `docs/features/platform/user-secret-store/design.md` 의 "배포 때 옮기기", "PR3 구현 개정", "PR3 원격 중계" 의 옮기기 줄, "운영 요청"

- 지금 옮기기는 `connector/secret/application/ConnectorSecretMigration.java` 다. 후보는 `ConnectorConnectionRepository.findMigrationCandidates`(`vault_stored` 가 참이거나 암호문이 없음)다. PR2 Control Plane 이 사본에서 옮긴 원격 연결은 암호문이 있고 `vault_stored` 가 거짓이라 여기서 빠진다
- SQL 은 플러그인이 원격인지 모른다. 그래서 데이터 마이그레이션 대신 후보에 `findRelayCandidates`(해제하지 않았고 `relay_tools` 가 빔)를 더하고, 카탈로그로 `relayed()` 인 것만 고른다(코디네이터 동의 2026-12-03)
- 카탈로그에 없는 연결은 건너뛰되 기동 로그에 "카탈로그 없음" 으로 따로 센다(코디네이터 2026-12-03). PR3c 판단에서 빠지지 않게 하려는 것이다. 첫 조회(`vault_stored` 나 암호문 없음)에서 온 연결만 센다. 두 번째 조회는 로컬 연결도 담아 원격인지 모르기 때문이다
- 원격 갈래는 `ConnectorSecretMigration` 이 500줄 상한에 닿지 않게 `connector/secret/application/ConnectorRemoteMigration.java` 로 뺀다
- 칸 없는 원격 연결은 중계로 바꾸지 않는다(PR3a 동작). 지금처럼 보관 파일만 지운다

## 의도 메모

- 원격 연결 하나의 순서: export, 감싸기와 대조(지금 그대로), 풀어 낸 값으로 `ConnectorRelayProbe.snapshot`, 주인 잠금 안에서 `relay_tools` 와 `vault_stored` 참 쓰기, `purgeRemote`(profile 마다 그 profile 의 가장 작은 바인딩 번호의 중계 주소), 재시작 대기, 완료. snapshot 이 실패하면 purge 하지 않고 건너뛴다(옛 정의와 사본으로 둔 채 다음 주기)
- 완료(`finish`)는 원격도 로컬과 같이 그 사이 붙은 바인딩의 profile 을 다시 본다
- 주기 로그는 `연결 값 옮기기: 옮김 N, 이미 옮김 N, 대조 실패 N, 남음 N, 건너뜀 N, 카탈로그 없음 N, 지운 파일 N, 정의 바꿈 N` 이다. 기동 때(`ApplicationReadyEvent`)는 대상이 없어도 이 줄을 남긴다. 예약 주기는 대상이 있을 때만 남긴다
- `relay_tools` 를 이미 쓴 원격 연결은 다시 뽑히지 않는다. `vault_stored` 가 참으로 남은 원격 연결(purge 실패)은 기존 후보 조건으로 다시 뽑힌다

## 작업 항목

### 1. `ConnectorSecretMigration`

- 후보: 두 조회를 합친 번호(중복 없이 순서대로). 두 번째 조회에서 온 번호는 카탈로그가 `relayed()` 일 때만 대상이다
- 카탈로그에 없는 연결의 수를 센다
- 원격이고 `relayed()` 면 위 순서로, 칸 없는 원격이면 지금처럼 `deleteVault` 로 끝낸다
- 기동 이벤트와 예약 주기를 나눠 기동 때 늘 로그를 남긴다
- `SecretMigrationCounts` 에 `catalogMissing` 를 더한다

### 2. 테스트 `backend/src/test/java/com/bifos/assistant/connector/secret/application/ConnectorSecretMigrationTest.java`

`ConnectorRelayProbe` 를 대역으로 두고 사례를 더하거나 고친다.

- 암호문이 있고 `vault_stored` 가 거짓인 칸 있는 원격 연결(PR2 가 사본에서 옮긴 모양)이 다시 뽑혀 `relay_tools` 가 쓰이고, `purgeRemote` 가 profile 마다 다른 중계 주소로 불리며, 바인딩이 재시작 대기다. 다시 돌리면 아무것도 부르지 않는다
- 보관 파일도 암호문도 없이 사본만 있는 원격 연결이 `env` 로 옮겨지고 같은 순서를 탄다
- snapshot 이 실패하면 purge 를 부르지 않고 건너뜀으로 세며 다음 주기에 다시 한다
- 칸 없는 원격 연결은 `purgeRemote` 와 snapshot 을 부르지 않고 `relay_tools` 가 비어도 다시 뽑히지 않는다
- 로컬 연결은 `relay_tools` 가 비어도 다시 뽑히지 않는다(재시작 대기가 늘지 않는다)
- 단추 연결(로컬)은 지금 사례가 그대로 통과한다
- 카탈로그에 없는 연결이 "카탈로그 없음" 으로 세어지고, 대상이 없을 때 기동 로그가 `남음 0` 을 담는다
- 원격 purge 가 실패한 연결과 옮기기 전에 확인이 `relay_tools` 를 쓴 연결이 다음 주기에 다시 뽑힌다
- 옮기는 사이 붙은 원격 바인딩의 profile 까지 `finish` 가 다시 purge 한다
- 기존 `remoteConnectionDeletesOnlyTheVault` 는 칸 없는 원격 사례로 바꿔 쓴다
- 로그와 예외에 합성 값, 주소가 없다

### 3. 문서

- `docs/features/platform/user-secret-store/design.md`: "PR3b 구현 개정" 절을 더한다(후보 조건, 카탈로그 없음 수, 기동 로그, 중계 session, `WWW-Authenticate`, 등록과 확인이 원격 서버에 직접 붙음, 지운 옛 갈래). "PR3 구현 개정" 의 데이터 마이그레이션 문장과 "운영 요청" 의 PR3b, PR3c 줄을 고친다
- `backend/docs/data-schema.md`: `connector_connection.relay_tools`
- `docs/code-architecture.md`: "사용자별 실행 경계" 의 원격 플러그인 줄과 "플러그인 비밀값을 두는 곳" 의 원격 사본
- `docs/features/connectors/connector/README.md`: Control Plane 의 원격 설치와 중계 경로 한 줄
- `hermes/plugins/dashboard-profile-api/README.md`: 원격 설치가 지금처럼 `.env` 에 쓴다는 줄을 `relay_url` 설치 기준으로 고친다
- `docs/features/platform/user-secret-store/README.md`: 지금 동작의 원격 사본 줄
- `hermes/docs/hermes-contract.md`: 원격 플러그인 설치 본문 줄
- `docs/adr/ADR-20261202-connector-secrets.md`: PR3 진행 줄
- 설계 "운영 요청" 에 PR3b 배포 전 Control Plane 에서 원격 서버로 나가는 연결 확인을 더한다

## 검증

```bash
cd backend && HEAVY_SLOTS=2 orch slot heavy -- ./gradlew test --tests 'com.bifos.assistant.connector.secret.*' --tests 'com.bifos.assistant.connector.ConnectorSecretsRegistrationTest' --tests 'com.bifos.assistant.hermes.HttpHermesConnectorValuesTest' --tests 'com.bifos.assistant.architecture.*'
node scripts/dev/check-local.ts --fast
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/connector/secret/application/ConnectorSecretMigration.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/secret/application/dto/SecretMigrationCounts.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/secret/application/ConnectorRemoteMigration.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/connector/secret/application/ConnectorSecretMigrationTest.java` | 수정 |
| `docs/features/platform/user-secret-store/design.md` | 수정 |
| `backend/docs/data-schema.md` | 수정 |
| `docs/code-architecture.md` | 수정 |
| `docs/features/connectors/connector/README.md` | 수정 |
| `hermes/plugins/dashboard-profile-api/README.md` | 수정 |
| `docs/features/platform/user-secret-store/README.md` | 수정 |
| `hermes/docs/hermes-contract.md` | 수정 |
| `docs/adr/ADR-20261202-connector-secrets.md` | 수정 |
