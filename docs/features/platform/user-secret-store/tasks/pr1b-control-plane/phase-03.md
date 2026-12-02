# Phase 03. 값 표식과 값 받기

**Execution profile**: standard

## 목표

도구 판정의 허용 답에 일회용 값 표식(`credential`)을 주고, 실행기가 `POST /internal/connector-values` 로 그 표식을 내 값을 받는다. 하위 에이전트의 끝 소식을 모든 등록에 적는다.

**범위 외**: 옮기기 작업(phase 04).

## 컨텍스트

**요구사항**: REQ3, REQ8

**근거 문서**: `docs/features/platform/user-secret-store/design.md` 의 "값 표식", "값 받기 경로", "지금 도는 실행"

- 요청자 판정은 `orchestration.application.SessionOwnerResolver.resolve` 다. 도구 판정이 같은 것을 쓴다
- 등록된 하위 에이전트 session 은 끝 소식(`stopped_at`)이 없고 등록 뒤 내장 위임 기한(`NativeDelegationSweep.DEADLINE`, 1시간)이 지나지 않았을 때만 지금 도는 것으로 본다
- 실행기 쪽 요청과 응답 모양은 `hermes/plugins/dashboard-profile-api/README.md` 의 "값 받기 요청" 이다

## 의도 메모

- 표식은 메모리에만 둔다(서버 한 대 전제). key 는 표식의 SHA-256 이다
- 거절 로그는 연결 번호와 까닭만 남긴다

## 작업 항목

### 1. `connector.secret.application.ConnectorCredentials`

발급(`issue`)과 받기(`redeem`)를 맡는다. 받기 순서는 설계 표의 1부터 6까지다.

### 2. 판정 응답

`ConnectorPolicyAnswer` 에 판정 줄 번호와 연결 번호를 더하고, `ConnectorPolicyController` 가 허용 답에 `credential` 을 넣는다.

### 3. 값 받기 경로와 보안 설정

`ConnectorValuesController`, `SecurityConfig` 의 `permitAll`, `ControlPlaneJwtFilter` 의 건너뛰기.

### 4. 끝 소식

`HermesSessionBindingRepository.recordStopOnly` 를 더해 `SubagentStopRecorder` 가 깨우지 않는 등록에도 `stopped_at` 을 적는다.

### 5. 테스트

`ConnectorCredentialsTest`(합성 사용자 A, B 와 실행 둘), `ConnectorValuesControllerTest`, `SubagentStopRecorderTest`.

## 검증

```bash
cd backend && ./gradlew test --tests '*ConnectorCredentials*' --tests '*ConnectorValuesController*' --tests '*SubagentStopRecorder*' --tests '*ConnectorPolicyController*'
```

## 변경 파일

| 파일 | 변경 |
| --- | --- |
| `backend/src/main/java/com/bifos/assistant/connector/secret/application/ConnectorCredentials.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/connector/secret/presentation/ConnectorValuesController.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/connector/approval/presentation/ConnectorPolicyController.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/orchestration/application/SubagentStopRecorder.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/shared/config/SecurityConfig.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/ConnectorCredentialsTest.java` | 신규 |
