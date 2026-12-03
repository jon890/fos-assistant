# Phase 01. 개인 구독의 profile 변경과 실행 시작 보호

**Execution profile**: standard

## 목표

토큰이 남아 있는 profile 을 공개하거나 넘기지 않고, 사진과 공용 실행을 보내기 전에 토큰의 사용 경로를 확인한다.

**범위 외**: PR4c 의 Hermes 틀 검사와 고정 버전 실측.

## 컨텍스트

**요구사항**: REQ1, REQ4, REQ5, REQ11, REQ12, REQ17, REQ18, REQ20

**근거 문서**: `docs/features/admin/claude-subscription/spec.md`, `docs/features/admin/claude-subscription/design.md`

`ProviderCredentialReflector` 가 쓰는 에이전트별 잠금을 공유한다. 공개 범위 변경과 주인 변경은 기존 행 잠금을 유지한다.

## 의도 메모

- 에이전트 잠금을 트랜잭션보다 먼저 잡는다. 토큰을 지우는 호출은 트랜잭션 밖에서 한다.
- 운영 코드 변경 예상은 상한 1,500줄 이내다.

## 작업 항목

### 1. 사용자와 관리자 경로는 같은 port 로 토큰 사본을 지운 뒤 공개 범위와 주인을 바꾼다. 새 비공개 에이전트는 커밋 뒤 토큰을 반영한다. 관리형이 아닌 비공개 에이전트는 삭제 전에 사본을 지운다.
### 2. 사용자 turn 과 위임 실행은 개인 구독으로 정한 경우 잠금 안에서 모델 해석을 다시 하고 실행 줄을 저장한다. 공용 모델이 기존 토큰을 읽을 수 있는지 확인한다.
### 3. Hermes 의 두 사진 판정을 현재 profile 설정으로 읽는 경로를 열고, 개인 구독 실행의 사진은 두 조건을 통과한 경우에만 보낸다.
### 4. `backend/src/test/java/com/bifos/assistant/subscription/ProviderCredentialReflectorTest.java` 와 Hermes 사진 판정 테스트

기능 README 와 바뀐 요청 경로의 회귀 테스트를 함께 갱신한다.

## 검증

```bash
cd backend && ./gradlew test --tests "*ProviderCredential*" --tests "*AgentLifecycleServiceTest" --tests "*AgentAdminServiceTest" --tests "*ModelCategory*" --tests "*AgentRunner*" --tests "*ChatAttachmentTurnTest"
python3 -m unittest discover -s hermes/tests -p test_dashboard_profile_api_model_provider_credentials.py
node scripts/dev/check-local.ts --fast
```

## 인수 검증 계획

코디네이터의 독립 검증에서 테스트가 통과한 원격 브랜치 head 를 받는다. 가짜 Hermes 가 실제 대시보드 형태로 답하는 테스트를 실행하고 아래 결과를 확인한다.

- 실행 중 공개 전환과 주인 변경은 거절되고, 실행이 없으면 사본이 지워진 뒤 변경된다. 새 비공개 에이전트는 사본이 생기고 관리형이 아닌 profile 은 에이전트를 삭제할 때 사본이 없어진다.
- 잠금의 첫 획득자가 전환인 경우 시작 쪽이 새 자격을 읽고, 실행인 경우 전환 쪽이 실행 줄을 읽는다.
- 사진 판정의 입력 모드와 모델 지원이 모두 참일 때만 실행을 보낸다. 나머지 응답과 호출 실패는 실행 실패와 대화 안내로 보인다.
- 토큰을 읽는 공용 모델은 해당 항목이 있는 비공개 에이전트에서만 거절된다. 꺼진 범주와 profile 기본 모델도 확인한다.

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ1 | 토큰이 없는 사용자와 공개 에이전트 | ModelCategoryAvailabilityTest 에서 공용 단계 검사 | 그룹 자격증명으로 쓰는 모델을 허용한다 | 로컬 | 코디네이터 | push 뒤 개발 검사 결과 확보 | PR 전 |
| REQ4 | 기존 토큰이 있는 사용자 | ProviderCredentialReflectorTest 에서 새 비공개 에이전트 생성 | 커밋 뒤 새 profile 에 한 번 쓴다 | 로컬 | 코디네이터 | push 뒤 개발 검사 결과 확보 | PR 전 |
| REQ5 | 사진을 첨부한 개인 구독 대화 | ChatAttachmentTurnTest 에서 원본 전달 허용 | 해석한 provider 와 모델로 사진을 보낸다 | 로컬 | 코디네이터 | push 뒤 개발 검사 결과 확보 | PR 전 |
| REQ11 | 비공개 에이전트의 토큰과 도는 실행 | ProviderCredentialReflectorTest 에서 공개 전환과 주인 변경, 삭제 실행 | 도는 실행 중에는 거절한다. 실행이 없을 때는 사본을 먼저 지운다 | 로컬 | 코디네이터 | push 뒤 개발 검사 결과 확보 | PR 전 |
| REQ12 | 처음 해석 뒤 공개 전환을 끝낸 에이전트 | ProviderCredentialReflectorTest 에서 개인 구독 실행 시작 | 잠금 안에서 공개 범위를 다시 읽고 공용 모델로 실행 줄을 만든다 | 로컬 | 코디네이터 | push 뒤 개발 검사 결과 확보 | PR 전 |
| REQ17 | 범주 꺼짐과 지우는 중인 항목 | ModelCategoryAvailabilityTest 에서 공용 토큰 판정 | 항목이 남은 비공개 에이전트에서 그 토큰을 읽는 공용 모델을 거절한다 | 로컬 | 코디네이터 | push 뒤 개발 검사 결과 확보 | PR 전 |
| REQ18 | 부모가 모델 단계를 고른 위임 | AgentRunnerConnectorContextTest 에서 위임 실행 | 해석한 모델과 단계를 위임 실행과 기록에 쓴다 | 로컬 | 코디네이터 | push 뒤 개발 검사 결과 확보 | PR 전 |
| REQ20 | 합성 profile 설정과 대시보드 응답 | Hermes 경로, HTTP 클라이언트, 개인 구독 사진 전송 테스트 | 두 판정이 원본 전달일 때만 보낸다. 거절 시 실패 줄과 알림을 남긴다 | 로컬 | 코디네이터 | push 뒤 개발 검사 결과 확보 | PR 전 |

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/agent/application/AgentLifecycleService.java` | 수정 (생성과 전환, 삭제) |
| `backend/src/main/java/com/bifos/assistant/admin/agent/application/AgentAdminService.java` | 수정 (관리자 생성과 전환) |
| `backend/src/main/java/com/bifos/assistant/subscription/application/ProviderCredentialReflector.java` | 수정 (새 profile 반영) |
| `backend/src/main/java/com/bifos/assistant/chat/turn/application/ChatTurnRunner.java` | 수정 (실행 시작과 사진 확인) |
| `backend/src/main/java/com/bifos/assistant/orchestration/application/AgentRunner.java` | 수정 (위임 실행 시작) |
| `backend/src/main/java/com/bifos/assistant/chat/modelchoice/application/ModelTierService.java` | 수정 (공용 실행 제한) |
| `backend/src/main/java/com/bifos/assistant/hermes/infra/HttpHermesModelProviderCredentialClient.java` | 수정 (사진 판정 호출) |
| `hermes/plugins/dashboard-profile-api/model_provider_credentials.py` | 수정 (사진 판정 경로) |
| `hermes/tests/test_dashboard_profile_api_model_provider_credentials.py` | 수정 (사진 판정 검사) |
| `docs/features/admin/claude-subscription/README.md` | 수정 (현재 동작) |
| `backend/src/test/java/com/bifos/assistant/subscription/ProviderCredentialReflectorTest.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/agent/application/AgentProfileChanges.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/agent/application/port/AgentProfileCredentials.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/chat/modelchoice/application/ModelCategoryAvailability.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/modelchoice/application/ModelExecutionStart.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/chat/modelchoice/application/SharedModelPolicy.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/chat/modelchoice/application/port/PersonalCredentials.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/turn/application/dto/Routed.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/hermes/application/port/HermesModelProviderCredentialClient.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/hermes/infra/ProfileModelDefaultsClient.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/subscription/application/StoredPersonalCredentials.java` | 수정 |
| `backend/src/main/resources/quality/bundles/claude-subscription.json` | 수정 |
| `backend/src/test/java/com/bifos/assistant/admin/model/GroupModelSettingServiceTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/agent/AgentAdminServiceTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/agent/AgentApiBaseUrlUpdateTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/agent/AgentProactiveCheckWritesAdminTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/chat/ChatAttachmentTurnTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/chat/ModelCategoryAvailabilityTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/chat/ModelCategoryResolutionTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/chat/ModelTierServiceTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/hermes/HttpHermesModelProviderCredentialClientTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/orchestration/AgentRunnerConnectorContextTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/orchestration/AgentRunnerSubmitFailureTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/testsupport/TestAgentProfileChanges.java` | 신규 |
| `hermes/plugins/dashboard-profile-api/README.md` | 수정 |
| `backend/src/test/java/com/bifos/assistant/testsupport/BackendIntegrationTest.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/agent/application/dto/PrivateAgentCreated.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/chat/modelchoice/domain/ModelResolutionFailure.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/chat/modelchoice/application/dto/StartedModelExecution.java` | 신규 |
