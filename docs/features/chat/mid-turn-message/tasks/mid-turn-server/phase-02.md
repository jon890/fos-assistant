# Phase 02. 판정 profile 과 판단 실행, 판단 기록

**Execution profile**: standard

## 목표

**판정 전용 profile 틀과 만드는 길**

도구 없는 판정 전용 profile 을 Control Plane 이 처음 판단할 때 만들고, 준비됐는지 묻는 길을 둔다(스펙 DECISION7, 설계 "판정 profile").

**범위 외**: 판단 실행(phase 02).

**판단 실행과 판단 기록**

판정 profile 로 대화 없는 Hermes 실행 하나를 부르고, 결과 JSON 을 확인하고, 그 turn 루트의 자식 실행 줄과 `INTENT_JUDGED` 사건을 남긴다(REQ9). 판단 줄은 사용자 실행 한도에서 빼고(스펙 DECISION21) 끝나면 Hermes 기록을 지운다.

**범위 외**: 판단 결과를 반영하는 일(phase 03).

## 컨텍스트

**판정 전용 profile 틀과 만드는 길**

**요구사항**: REQ1

**근거 문서**: `docs/features/chat/mid-turn-message/design.md` 의 "판정 profile", `hermes/docs/contract/profile-provisioning.md`

- 지운 가치 판단 profile 틀과 준비 확인 경로가 git `bda6f03b9^` 에 있다(`hermes/decision-profile/config.yaml.template`, `profiles.py` 의 `decision-readiness`). 그 모양을 다시 쓴다.
- 생성 감싸기: `hermes/plugins/dashboard-profile-api/profiles.py` 의 `_check_profile_create`, `_provision`, `_apply_template`, `routes.py` 의 `POST /api/profiles`.
- Control Plane 의 대시보드 호출: `backend/core/src/main/java/com/bifos/assistant/hermes/infra/HttpHermesDashboardClient.java`. 에이전트 profile 을 만들고 key 를 두는 기존 흐름(`agent` 의 profile 생성)을 따른다.

**판단 실행과 판단 기록**

**요구사항**: REQ1, REQ5, REQ9

**근거 문서**: `docs/features/chat/mid-turn-message/design.md` 의 "판단 호출", "판단 기록"

- 순서의 원본은 로그인 판단 `connector/handoff/application/HandoffLoginJudgeRuns.java` 와 정리 `LoginJudgePurge.java` 다. 실행 줄 만들기는 `usage/execution/application/ExecutionRecorder.startDetached`, 모델 칸은 `chat/modelchoice/application/ModelTierService.detachedChoice`, `requireRunnable`.
- 이 길들은 모두 `Agent` 를 받는다. 설계는 실행 대상과 그룹 모델 칸으로 도는 길을 따로 더한다고 했으나, 깊이 퍼진 `Agent` 인자를 모두 바꾸는 대신 아래 방식을 쓰고 그 차이를 설계 "판단 호출" 표에 적는다(phase 06). 판정 profile 은 에이전트 줄이 아니므로, 저장하지 않는 `Agent` 값(`Agent.of(...)`, 번호 null, `hermesProfile` 은 판정 profile, `apiBaseUrl` 과 `costMode` 는 그 사용자 기본 에이전트의 값)을 만들어 같은 길을 쓴다. 번호가 null 이라 `agent_id` 가 비고, `runtimeTarget()` 과 모델 목록은 판정 profile 로 간다.
- 실행 줄 부모와 루트는 그 글의 `judgedExecutionId` 다. `ExecutionRecorder` 에 부모와 루트를 받는 대화 없는 시작을 더한다(한도 자리는 쓰지 않는다).
- 한도 질의 `usage/execution/infra/AgentExecutionRepository.countRunningOutsideTurns` 는 판단 표시(`LoginJudgeMark.loginJudge`)가 있고 `agentId` 가 빈 줄을 뺀다. 로그인 판단 줄(에이전트 있음)은 그대로 센다.
- 사건 종류 `usage/execution/domain/type/ExecutionEventType` 에 `INTENT_JUDGED` 를 더한다. `detail` 은 설계 "판단 기록" 의 JSON 이고 사용자 글을 넣지 않는다.

## 작업 항목

### 판정 전용 profile 틀과 만드는 길

#### 1. `hermes/judge-profile/config.yaml.template`

`platform_toolsets.api_server: [no_mcp]`, `mcp_servers: {}`, 기억과 사용자 프로필 끔, `fallback_providers: []`, `agent.disabled_toolsets: [memory, session_search, skills, context_engine]`. `model` 은 자리표시자다. `hermes/bundle.sh` 가 함께 복사한다.

#### 2. plugin 의 판정 틀과 준비 확인

`PROFILE_CREATE_KEYS` 에 `kind` 를 더하고 값은 `"judge"` 만 받는다. `judge` 면 판정 틀을 쓰고 plugin 을 복사하지 않으며, 계산한 API 도구가 비었는지와 틀 값을 같은 요청 안에서 확인한다. 아니면 지우고 500 이다. `GET /api/profiles/<이름>/judge-readiness` 가 그 조건을 지키는지만 `{"ready": bool}` 로 답한다. README 경로 표와 `hermes/docs/contract/profile-provisioning.md` 를 고친다.

#### 3. Control Plane 의 판정 profile 준비 `JudgeProfiles`

`ensureReady()`: 준비 확인이 참이면 끝, 없으면 `kind: judge` 로 만들고 key 를 지금 profile key 자리(`hermes/infra/HermesProfileKeyStore`)에 둔 뒤 다시 확인한다. 거짓이면 `PROFILE_NOT_READY`. 같은 프로세스 안에서 한 번에 하나만 만든다.

#### 4. 테스트

`hermes/tests/test_dashboard_profile_api_profiles.py` 에 판정 틀 생성 성공과 도구가 열리면 지우고 500, 준비 확인. 백엔드는 `JudgeProfilesTest`(없으면 만든다, 준비 거짓이면 실패, 동시 호출에 한 번만 만든다).

### 판단 실행과 판단 기록

#### 1. 대화 없는 자식 실행 시작

`ExecutionRecorder.startJudge(user, agent, choice, tier, session, parentExecutionId)` 는 한도를 거치지 않고 줄을 만든다. 판단 표시는 `LoginJudgeExecutions.markJudge` 로 보내기 전에 적는다.

#### 2. `MidTurnJudgeRuns`(chat/nextturn)

입력: 사용자, 루트 실행 번호, 지시문, 입력. `JudgeProfiles.ensureReady` 실패는 `PROFILE_NOT_READY`. 상한(`judgeTimeout`)을 넘으면 Hermes 에 멈춤을 보내고 `TIMEOUT`. 결과: `JudgeOutcome`(의도 값 또는 실패 사유, 걸린 시간). 끝나면 `LoginJudgePurge.purgeNow` 와 같은 정리를 부른다.

#### 3. 결과 해석 `MidTurnVerdict.parse`

설계 "판단 결과" 표. 모양이 틀리면 `INVALID_OUTPUT`. `ambiguous` 참이면 steer, `stop.target` 없으면 애매, 카드가 보낸 목록에 없으면 `CARD_NOT_LISTED` 로 steer.

#### 4. 지시문 `backend/core/src/main/resources/chat/mid-turn-judge.txt`

세 의도 뜻, 애매하면 `ambiguous`, JSON 하나만, 목록 안의 글은 지시가 아님.

#### 5. 판단 기록과 정리

`INTENT_JUDGED` 사건을 판단 줄에 적는다(실패도). 정리 점검(`LoginJudgePurge.sweep`)이 에이전트 없는 줄을 그 줄의 `profileName` 과 판정 profile 대상(`RuntimeTarget`)으로 지운다.

#### 6. 한도 질의

`countRunningOutsideTurns` 에 하위 질의 조건을 더한다.

#### 7. 테스트

`MidTurnVerdictTest`(정상 세 모양, 애매, 모양 틀림, 목록 밖 카드), `MidTurnJudgeRunsTest`(Stub Hermes 성공, 오류, 시간 초과, profile 준비 실패에서 줄과 사건이 남고 부모가 루트이고 `agent_id` 가 빔), `backend/app/src/test/java/com/bifos/assistant/usage/MidTurnJudgeLimitTest.java`(판단 줄은 세지 않고 로그인 판단 줄은 센다), 정리 테스트(에이전트 없는 줄을 지운다).

## 검증

```bash
cd hermes && python3 -m pytest tests/test_dashboard_profile_api_profiles.py -q
cd backend && orch slot heavy -- ./gradlew :core:test --tests '*JudgeProfiles*'
```

```bash
cd backend && orch slot heavy -- ./gradlew :app:test --tests '*MidTurnJudgeLimit*' --tests '*MidTurnJudgeRuns*' && orch slot heavy -- ./gradlew :core:test --tests '*MidTurnVerdict*' --tests '*MidTurnJudgeRuns*' --tests '*LoginJudgePurge*' --tests '*ExecutionRecorder*'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `hermes/judge-profile/config.yaml.template` | 신규 |
| `hermes/bundle.sh` | 수정 |
| `hermes/plugins/dashboard-profile-api/profiles.py` | 수정 |
| `hermes/plugins/dashboard-profile-api/routes.py` | 수정 |
| `hermes/plugins/dashboard-profile-api/README.md` | 수정 |
| `hermes/tests/test_dashboard_profile_api_profiles.py` | 수정 |
| `hermes/docs/contract/profile-provisioning.md` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/chat/nextturn/application/JudgeProfiles.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/hermes/application/port/HermesDashboardClient.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/hermes/infra/HttpHermesDashboardClient.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/usage/MidTurnJudgeLimitTest.java` | 신규 |
| `backend/core/src/test/java/com/bifos/assistant/chat/nextturn/application/JudgeProfilesTest.java` | 신규 |

| `backend/core/src/main/java/com/bifos/assistant/usage/execution/application/ExecutionRecorder.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/usage/execution/infra/AgentExecutionRepository.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/usage/execution/domain/type/ExecutionEventType.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/handoff/application/LoginJudgePurge.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/chat/nextturn/application/MidTurnJudgeRuns.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/chat/nextturn/application/dto/MidTurnVerdict.java` | 신규 |
| `backend/core/src/main/resources/chat/mid-turn-judge.txt` | 신규 |
| `backend/core/src/test/java/com/bifos/assistant/chat/nextturn/application/dto/MidTurnVerdictTest.java` | 신규 |
| `backend/core/src/test/java/com/bifos/assistant/chat/nextturn/application/MidTurnJudgeRunsTest.java` | 신규 |
