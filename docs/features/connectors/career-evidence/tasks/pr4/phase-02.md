# Phase 02. Control Plane 의 시작 사례와 전문 에이전트 셸

**Execution profile**: deep

## 목표

카탈로그의 `start_use_case` 와 `agent_skills[].sandbox_env` 를 읽어 연결 요약에 시작 사례와 셸 필요 여부를 내고, 바인딩마다 빠진 스킬을 내며, 셸이 필요한 플러그인의 전문 에이전트를 붙이기 전에 셸, 파일, 코드 실행을 실행 공간 필수로 켜 보고 만든다.

**범위 외**: 화면(phase 03). 이미 있는 에이전트의 도구는 바꾸지 않는다.

## 컨텍스트

**요구사항**: REQ12, REQ13

**근거 문서**: `docs/features/connectors/career-evidence/design.md` 의 "전문 에이전트의 셸", "시작 단추", `docs/adr/ADR-20261201-specialist-sandbox.md`

- 카탈로그 해석은 `backend/src/main/java/com/bifos/assistant/hermes/infra/ConnectorCatalogDecoder.java`, 결과는 `hermes/application/dto/ConnectorManifest.java`(정식 생성자 하나와 옛 칸을 모르는 위임 생성자들)다.
- 연결 요약은 `connector/connection/application/dto/ConnectorSummary.java` 를 `ConnectorConnectionService.catalog` 가 만들고 `presentation/ConnectionDtos.ConnectorView` 가 낸다. 붙은 에이전트 줄은 `BoundAgentSummary.from(ConnectorBinding)` 이고 `ConnectionDtos.BoundAgentView` 가 낸다. 바인딩의 빠진 스킬은 `ConnectorBinding.skippedSkills()` 다.
- `SpecialistAgentCreator.create` 는 만들기, 성격 틀, 붙이기, 떼기 순서다. 처음 연결의 자동 만들기(`createIfUnbound`), "다시 만들기" 와 만들기 제안(`SpecialistAgentController`), 대화의 승인 카드(`connector/action/application/ConnectorAttachRunner`)가 모두 이 메서드를 지난다. 승인 카드 경로도 같은 규칙으로 셸을 켜고 실제로 켰을 때만 결과 줄에 알린다(사용자 결정 2026-12-02, 스펙 DECISION40 개정 줄).
- `agent/application/AgentDefaultToolsets.apply(Agent, List<String>)` 가 실행 공간 필수 쓰기를 해 보고, `AGENT_SANDBOX_UNAVAILABLE`(409)면 셸 계열을 뺀 나머지만 쓰며, 그 밖의 실패는 로그만 남기고 빈 목록을 돌려준다. 새 비공개 에이전트에는 올린 스킬이 없어 비밀 요청 검사로 빠지지 않는다.

## 의도 메모

- 셸 켜기에 `AgentDefaultToolsets.apply` 를 다시 쓴다. 409 처리와 실패 흡수가 ADR-20261008 / default-toolsets 와 같아야 하기 때문이다(ADR-20261201 / specialist-sandbox 의 "셸을 켜는 판정과 409 처리는 그 ADR 과 같다").
- 셸 켜기를 붙이기 앞에 둔다. 대시보드가 붙이기 때 셸 설정의 `docker_env` 로 스킬 설치를 판정하기 때문이다.
- 화면의 셸 경고는 에이전트의 실제 도구 상태로 정한다. 그 상태는 이미 있는 `GET /api/v1/agents/{code}/tools` 가 주인에게 내므로 연결 요약에 Hermes 조회를 더하지 않는다(연결 화면은 반영을 기다리며 요약을 다시 읽는다).

## 작업 항목

### 1. `ConnectorManifest`

정식 생성자에 `ConnectorUseCase startUseCase`(선언하지 않았거나 찾지 못하면 null)와 `boolean needsShell`(에이전트용 스킬 가운데 `sandbox_env` 가 비지 않은 것이 있다)을 더한다. 지금 정식 생성자(브리핑까지)는 둘을 null, 거짓으로 넘기는 위임 생성자로 남긴다. Javadoc 에 두 칸을 적는다.

### 2. `ConnectorCatalogDecoder`

`start_use_case` 가 문자열이면 같은 항목의 `use_cases` 에서 `id` 가 같은 사례를 찾는다. 없으면 null 이다. `agent_skills` 가 배열이면 항목의 `sandbox_env` 배열에 비지 않은 문자열이 하나라도 있는지로 `needsShell` 을 정한다. 모양이 틀리면 거짓이고 카탈로그의 나머지는 그대로 읽는다.

### 3. `ConnectorSummary`, `ConnectorConnectionService.catalog`, `ConnectionDtos.ConnectorView`

요약에 `startUseCase`(null 가능)와 `needsShell` 을 더하고, 응답 칸은 `startUseCase: {id, title, prompt} | null` 과 `needsShell: boolean` 이다. 카탈로그에서 빠진 연결은 null, 거짓이다. `ConnectorConnectionService` 는 496줄이라 생성자 인자 두 줄만 더하고 다른 코드를 넣지 않는다(파일 길이 상한 500줄).

### 4. `BoundAgentSummary`, `ConnectionDtos.BoundAgentView`

`List<SkippedSkill> skippedSkills` 를 더해 `ConnectorBinding.skippedSkills()` 를 낸다. 응답 칸은 `skippedSkills: [{name, reasons}]` 로 `AgentConnectionResponse` 와 같은 꼴이다.

### 5. `SpecialistAgentCreator.create`

성격 틀을 쓴 뒤, 붙이기 전에 `manifest.needsShell()` 이면 `AgentDefaultToolsets.apply(agent, List.of("terminal", "file", "code_execution"))` 를 부른다. 이름은 `AgentToolPolicy` 에 상수가 있으면 그것을 쓴다. 돌려받은 목록에 `terminal` 이 있으면 셸을 켠 것으로 보고 `SpecialistAgent.shellEnabled` 로 돌려준다(옛 4인자 생성자는 거짓으로 남긴다). 클래스 Javadoc 의 순서 문장과 ADR 링크를 고친다.

### 5-1. `ConnectorAttachRunner`

`shellEnabled` 이면 결과 줄 끝에 "이 에이전트에 명령 실행, 파일, 코드 실행 도구를 켰어요. 에이전트 도구 화면에서 끌 수 있어요"(`SHELL_ENABLED`)를 붙인다.

### 6. 테스트

- `SpecialistAgentCreatorTest`: 셸이 필요한 매니페스트(`needsShell` 참)면 붙이기 전에 실행 공간 쓰기로 세 도구를 쓰고, 실행 공간 쓰기가 `AGENT_SANDBOX_UNAVAILABLE` 이면 셸 없이 만들어 붙이며, 그 밖의 실패도 셸 없이 만들고, 셸이 필요 없는 매니페스트면 도구 쓰기를 부르지 않는지 본다. 자동 만들기(`createIfUnbound`)와 다시 만들기가 같은 결과인지는 `ConnectorAutoSpecialistTest` 의 한 사례로 본다.
- 카탈로그 해석: 카탈로그 해석을 보는 기존 테스트(`HttpHermesConnectorClientTest`)에 `start_use_case` 가 있는 사례와 없는 `id`, `agent_skills` 의 `sandbox_env` 가 있는 경우와 빈 경우를 더한다.
- 연결 요약: `ConnectorConnectionControllerTest` 에 `startUseCase`, `needsShell`, 카탈로그와 내 연결 응답 바인딩의 `skippedSkills` 칸을 더한다. 옛 생성자를 쓰는 다른 테스트가 그대로 컴파일되도록 `ConnectorSummary`, `BoundAgentSummary` 에도 옛 생성자를 위임 생성자로 남긴다.
- 승인 카드: `ConnectorAttachRunnerTest` 에 셸을 켰을 때만 결과 줄에 알리는지 더한다.

### 7. 문서

`docs/features/agent/agent-team/README.md` 의 "전문 에이전트 만들기" 에 셸이 필요한 플러그인이면 붙이기 전에 셸, 파일, 코드 실행을 켜 보고 정책이 받지 않으면 셸 없이 만든다는 지금 동작을 적는다. `docs/features/connectors/connector/README.md` 의 응답 칸 목록에 `startUseCase`, `needsShell`, 바인딩 `skippedSkills` 를 적는다. 설계 "전문 에이전트의 셸" 의 도구 상태 줄과 경로 목록, `docs/adr/ADR-20261201-specialist-sandbox.md` 의 화면 판단 문장, 스펙 DECISION40 의 개정 줄을 지금 동작에 맞춘다(rule-53).

## 검증

```bash
cd backend && ./gradlew test --tests 'com.bifos.assistant.connector.SpecialistAgentCreatorTest' --tests 'com.bifos.assistant.connector.ConnectorAutoSpecialistTest' --tests 'com.bifos.assistant.hermes.HttpHermesConnectorClientTest' --tests 'com.bifos.assistant.connector.ConnectorConnectionControllerTest' --tests 'com.bifos.assistant.connector.action.application.ConnectorAttachRunnerTest'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/hermes/application/dto/ConnectorManifest.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/hermes/infra/ConnectorCatalogDecoder.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/connection/application/dto/ConnectorSummary.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/connection/application/dto/BoundAgentSummary.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/connection/application/ConnectorConnectionService.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/connection/application/SpecialistAgentCreator.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/connection/presentation/ConnectionDtos.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/connection/application/dto/SpecialistAgent.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/action/application/ConnectorAttachRunner.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/action/application/ConnectorAttachRunnerTest.java` | 수정 |
| `docs/features/connectors/career-evidence/spec.md` | 수정 (DECISION40 개정 줄) |
| `docs/features/connectors/career-evidence/design.md` | 수정 |
| `docs/adr/ADR-20261201-specialist-sandbox.md` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/SpecialistAgentCreatorTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/ConnectorAutoSpecialistTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/hermes/HttpHermesConnectorClientTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/ConnectorConnectionControllerTest.java` | 수정 |
| `docs/features/agent/agent-team/README.md` | 수정 |
| `docs/features/connectors/connector/README.md` | 수정 |
