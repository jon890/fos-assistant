# Phase 01. 플러그인 설치본 마운트

**Execution profile**: standard

## 목표

기존 docker 셸의 플러그인 바인딩에서 운영이 배포한 설치본을 읽기 전용으로 붙여 스킬 실행기가 쓸 경로를 준다.

**범위 외**: 전문 에이전트 셸 켜기, 시작 단추, 운영 정책 변경.

## 컨텍스트

**요구사항**: REQ9

**근거 문서**: `docs/features/connectors/career-evidence/spec.md`, `docs/features/connectors/career-evidence/design.md`

대시보드의 `_sandbox_policy` 와 `_sandbox_terminal` 이 셸의 마운트와 env 를 정한다. `_connector_bind_config` 가 profile 설정과 바인딩 기록을 같은 쓰기에서 갱신한다.

## 의도 메모

- 설정이 없는 기존 운영 profile 의 정책 env 를 유지한다. 충돌하거나 설치본을 검사하지 못하면 같은 이름을 제거한다.
- 바인딩 자체의 값과 보관 파일은 플러그인 프로세스에만 둔다.

## 작업 항목

### 1. 셸 마운트

설치본의 호스트 루트와 Hermes 쪽 경로를 설정으로 받고 사용자별 쓰기 경로와의 겹침을 검사한다. 묶음 바로 아래 디렉터리 하나를 링크 없이 열고 내부 트리와 보관 파일 위치를 검사한다.
### 2. 바인딩과 도구 저장

붙이기와 떼기의 변경 후 바인딩으로 터미널 설정을 만든다. 붙이기는 최종 터미널의 env 로 에이전트용 스킬을 판정한다. 도구 저장도 이미 붙은 플러그인을 읽는다.
### 3. 떼기 계약

Control Plane 의 떼기 요청에 에이전트 주인을 넣고 새 대시보드부터 배포하는 계약을 문서에 쓴다.
### 4. 배포 묶음과 문서

플러그인 묶음에 비밀 파일과 링크를 허용하지 않는다. 기능 README 와 마운트 설정 문서를 맞춘다.

### 5. 회귀 테스트

`hermes/tests/test_dashboard_profile_api_connector_mount.py` 에서 정상 마운트, 충돌, 실패, 호환을 확인하고 Java 테스트에서 떼기 본문의 값을 확인한다.

## 검증

```bash
PYTHONDONTWRITEBYTECODE=1 python3 -m unittest discover -s hermes/tests -p test_dashboard_profile_api_connector_mount.py
cd backend && ./gradlew test --tests '*HttpHermesConnectorClientTest' --tests '*ConnectorBindingServiceTest' --tests '*ConnectorUserPurgeTest'
node scripts/dev/check-local.ts --fast
```

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
|---|---|---|---|---|---|---|---|
| REQ9 | 임시 묶음과 보관 디렉터리 | 플러그인을 붙이고 도구를 저장한 뒤 뗀다 | 그 profile 의 셸에만 읽기 전용 설치본과 경로가 생기며, 떼면 제거된다 | 로컬 | 코디네이터 | push 뒤 독립 검증 | PR 전 |
| REQ9 | 플러그인 두 개와 기존 profile | 중간 또는 내부 링크, 설치본 안 보관 파일, 정책 값만 있는 기존 profile 을 대조한다 | 충돌과 경로 실패 시 마운트와 최종 env 가 빠지고 스킬은 건너뛴다. 새 설정이 없는 기존 정책은 동작한다 | 로컬 | 코디네이터 | push 뒤 독립 검증 | PR 전 |
| REQ9 | 두 번째 사용자 | 그 사용자의 에이전트에서 플러그인을 연결하고 커리어 스킬을 실행한다 | 사용자 작업 폴더에서 실행기가 돌고 비밀 파일은 보이지 않는다 | 운영 | 코디네이터 | 배포 (PR3, PR4 및 운영 설정) | PR 뒤 |

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/agent/domain/Agent.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/connection/application/ConnectorBindingService.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/connection/application/ConnectorConnectionPurge.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/connection/domain/DetachTarget.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/connection/infra/ConnectorBindingRepository.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/hermes/application/port/HermesConnectorClient.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/hermes/infra/HttpHermesConnectorClient.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/agent/AgentLifecycleServiceTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/AgentConnectionControllerTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/ConnectorAutoSpecialistTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/ConnectorBindingHttpFixture.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/ConnectorBindingServiceTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/ConnectorConnectionServiceLockTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/ConnectorConnectionServiceTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/ConnectorOAuthRevokeTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/ConnectorUserPurgeTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/SpecialistAgentCreatorTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/hermes/HttpHermesConnectorClientTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/mcp/McpConnectorAttachToolTest.java` | 수정 |
| `docs/features/connectors/career-evidence/README.md` | 수정 |
| `hermes/README.md` | 수정 |
| `hermes/connectors/README.md` | 수정 |
| `hermes/connectors/package.ts` | 수정 |
| `hermes/plugins/dashboard-profile-api/README.md` | 수정 |
| `hermes/plugins/dashboard-profile-api/connector_binding.py` | 수정 |
| `hermes/plugins/dashboard-profile-api/connector_install.py` | 수정 |
| `hermes/plugins/dashboard-profile-api/sandbox.py` | 수정 |
| `hermes/plugins/dashboard-profile-api/sandbox_connector_mount.py` | 신규 |
| `hermes/plugins/dashboard-profile-api/toolconfig.py` | 수정 |
| `hermes/tests/test_dashboard_profile_api_connector_mount.py` | 신규 |
| `hermes/plugins/dashboard-profile-api/__init__.py` | 수정 |
| `hermes/tests/test_dashboard_failure_logs.py` | 수정 |
| `hermes/connectors/package.test.ts` | 수정 |
| `hermes/docs/code-architecture.md` | 수정 |
| `hermes/docs/hermes-contract.md` | 수정 |
| `docs/features/connectors/connector/README.md` | 수정 |
