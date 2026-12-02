# Phase 04. 옮기기 작업과 웹 표시, 문서

**Execution profile**: standard

## 목표

Control Plane 이 뜬 뒤와 10분마다 보관 파일의 값을 암호문 칸으로 옮기고 대조한 뒤 대시보드에 지우기와 정의 바꾸기를 시킨다. 웹이 저장 거절 문구와 직접 입력 연결의 "다시 연결해 주세요" 를 보인다. 바뀐 계약 문서를 고친다.

**범위 외**: OAuth 파일과 원격 사본(PR2, PR3).

## 컨텍스트

**요구사항**: REQ5, REQ2

**근거 문서**: `docs/features/platform/user-secret-store/design.md` 의 "배포 때 옮기기", "다른 기능의 규칙 변경"

- 대시보드 경로는 `hermes/plugins/dashboard-profile-api/README.md` 의 `connector-secrets/export`, `purge` 다. purge 는 원격 플러그인을 400 으로 거절한다
- 정의를 바꾼 바인딩은 재시작 대기로 둔다(`ConnectorBinding` 의 재시작 대기 표시)

## 의도 메모

- 원격 플러그인 연결은 export 와 대조만 하고 purge 하지 않는다. 대조가 끝나면 `vault_stored` 를 거짓으로 둔다. 남은 원격 사본은 PR3 이 다시 연다
- 옛 대시보드(카탈로그에 `transport` 없음)면 옮기기를 건너뛴다

## 작업 항목

### 1. `ConnectorSecretMigration`

기동 뒤 한 번, 남은 대상이 있으면 10분마다. 연결마다 주인 행을 잠그고 export, 감싸기, 대조, purge, 재시작 대기, `vault_stored` 를 처리한다. 주기마다 수만 담은 로그 한 줄.

### 2. 웹

`web/src/lib/connection-oauth.ts` 가 직접 입력 연결의 `reconnectRequired` 를 읽고, 연결 화면이 표시를 보인다. 연결 저장 거절(`SECRET_STORE_UNAVAILABLE`)은 "지금은 연결 값을 저장할 수 없어요. 관리자에게 알려 주세요." 다.

### 3. 문서

설계의 개정 줄, 기능 README, `code-architecture.md`, `backend/docs/data-schema.md`, 플러그인 정책과 연결 README, MCP README, `hermes-contract.md` 의 카탈로그 칸.

### 4. 테스트

`ConnectorSecretMigrationTest`(보관 파일, 사본, 풀 수 없음, 원격, 대시보드 닿지 못함, purge 실패 뒤 다시 하기, 다시 돌려도 바뀌지 않음), 웹 노드 테스트.

## 검증

```bash
cd backend && ./gradlew test --tests '*ConnectorSecretMigration*'
node scripts/dev/check-local.ts --fast
```

## 변경 파일

| 파일 | 변경 |
| --- | --- |
| `backend/src/main/java/com/bifos/assistant/connector/secret/application/ConnectorSecretMigration.java` | 신규 |
| `web/src/lib/connection-oauth.ts` | 수정 |
| `docs/features/platform/user-secret-store/design.md` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/secret/application/ConnectorSecretMigrationTest.java` | 신규 |
