# Phase 02. 실행 밖 호출의 값

**Execution profile**: standard

## 목표

Control Plane 이 실행 밖에서 대시보드를 부르는 경로(브리핑 줄, 사건 감지, 원고 스냅샷, 승인 실행, 금융 준비)의 본문에 그 연결의 값을 넣는다.

**범위 외**: 확인과 선택지(phase 01), 값 표식(phase 03).

## 컨텍스트

**요구사항**: REQ4

**근거 문서**: `docs/features/platform/user-secret-store/design.md` 의 "Control Plane 이 부르는 경로"

- 대시보드는 본문 `values` 가 있으면 파일을 읽지 않는다(`connector_launch._binding_env`). 없으면 지금처럼 보관 파일을 읽는다
- 아직 옮기지 못한 연결(암호문이 없고 `vault_stored` 가 참)은 지금처럼 값을 넣지 않는다

## 의도 메모

- 값을 꺼내는 곳은 `ConnectorSecretStore.requestValues(connection)` 하나로 모은다. 호출하는 쪽은 연결 번호만 안다

## 작업 항목

### 1. 클라이언트 본문

`HermesConnectorClient.execute`, `prepare`, `executeApproved`, `HermesEventFeedClient.listEvents`, `HttpContentDraftSnapshotClient` 에 선택 값(`ConnectorRequestValues`)을 더한다.

### 2. 호출하는 쪽

승인 실행(`ConnectorActionApproval`), 금융 준비(`ConnectorFinancialProducer` 등), 사건 감지(`ConnectorEventWatches` 와 호출 경로), 원고 스냅샷, 브리핑(`ConnectorVerifier.briefing`)이 값을 넘긴다.

### 3. 테스트

`HttpContentDraftSnapshotClientTest` 와 각 클라이언트 테스트가 `values` 가 있을 때와 없을 때의 본문을 본다.

## 검증

```bash
cd backend && ./gradlew test --tests '*HttpHermesConnectorClient*' --tests '*HttpHermesEventFeedClient*' --tests '*ContentDraftSnapshot*'
```

## 변경 파일

| 파일 | 변경 |
| --- | --- |
| `backend/src/main/java/com/bifos/assistant/hermes/application/port/HermesConnectorClient.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/hermes/infra/HttpHermesEventFeedClient.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/hermes/infra/HttpContentDraftSnapshotClient.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/hermes/HttpContentDraftSnapshotClientTest.java` | 수정 |
