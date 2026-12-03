# Phase 04. PR3b 만 배포돼도 끊기지 않게 막기와 문서

**Execution profile**: standard

## 목표

사본으로 붙은 원격 연결의 다시 옮기기를 PR3b2 로 미루면서, 이 PR 만 배포돼도 원격 도구가 끊기지 않고 PR3b2 가 그 연결을 다시 뽑을 수 있게 둔다. 문서를 구현에 맞춘다.

**범위 외**: 원격 연결 다시 옮기기, 원격 purge, 기동 로그(PR3b2). 계획은 저장소 밖 orch 데이터 폴더의 `pr3b2-remote-migration` 에 있다.

## 컨텍스트

**요구사항**: REQ5, REQ8

**근거 문서**: `docs/features/platform/user-secret-store/design.md` 의 "PR3b 구현 개정", "PR 나눔", "운영 요청"

- phase 03 커밋 뒤 운영 코드가 1338줄이라 저장소 규칙(`scripts/pr/pr-size-hook.mjs`)대로 남은 phase 를 미룬다
- 미루면 두 빈틈이 생긴다. 마지막 목록이 없는 옛 원격 연결에 바인딩을 붙이면 중계로 설치되는데, 값 없는 목록 요청을 거절하는 원격 서버면 중계가 답할 목록이 없다. 지금 옮기기는 칸 있는 원격 연결의 보관 파일만 지우고 `vault_stored` 를 거짓으로 둬, 확인이 `relay_tools` 를 쓴 연결은 PR3b2 의 후보에서 빠진다

## 작업 항목

### 1. 설치

`ConnectorInstallAttempts` 가 `relayed` 를 `declared.relayed() && connection.relayTools() != null` 로 채운다. 목록 없는 옛 원격 연결은 지금처럼 값 사본으로 설치한다.

### 2. 옮기기

`ConnectorSecretMigration.purge` 의 원격 갈래는 보관 파일을 지운 뒤 칸 있는 원격 플러그인이면 거짓을 돌려 `vault_stored` 를 참으로 남긴다. 칸 없는 원격 플러그인은 지금처럼 끝낸다.

### 3. 테스트

- `ConnectorSecretMigrationTest`: 칸 있는 원격 연결은 보관 파일만 지우고 옮기기 대상으로 남으며 원격 purge 를 부르지 않는다. 칸 없는 원격 연결은 지금 사례가 그대로 통과한다
- `ConnectorSecretsRegistrationTest`: 마지막 목록이 없는 원격 연결에 붙이는 바인딩은 값으로 설치한다

### 4. 문서

설계의 "PR3b 구현 개정", "PR 나눔", "운영 요청", 기능 README, `code-architecture.md`, `data-schema.md`, 연결 README, 대시보드 README, `hermes-contract.md`, ADR-20261202 의 진행 줄.

## 검증

```bash
cd backend && HEAVY_SLOTS=2 orch slot heavy -- ./gradlew test --tests 'com.bifos.assistant.connector.secret.*' --tests 'com.bifos.assistant.connector.ConnectorSecretsRegistrationTest'
node scripts/dev/check-local.ts --fast
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/connector/connection/application/ConnectorInstallAttempts.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/connection/application/dto/ConnectorBindingAttempt.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/secret/application/ConnectorSecretMigration.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/secret/application/ConnectorSecretMigrationTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/ConnectorSecretsRegistrationTest.java` | 수정 |
| `docs/features/platform/user-secret-store/design.md` | 수정 |
| `docs/features/platform/user-secret-store/README.md` | 수정 |
| `docs/code-architecture.md` | 수정 |
| `backend/docs/data-schema.md` | 수정 |
| `docs/features/connectors/connector/README.md` | 수정 |
| `hermes/plugins/dashboard-profile-api/README.md` | 수정 |
| `hermes/docs/hermes-contract.md` | 수정 |
| `docs/adr/ADR-20261202-connector-secrets.md` | 수정 |
