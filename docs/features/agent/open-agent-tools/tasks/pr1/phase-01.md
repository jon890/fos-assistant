# Phase 01. 주인 등급과 모든 만들기 경로의 기본 도구, 주인 바꾸기

**Execution profile**: standard

## 목표

셸, 파일, 코드 실행, 그림 만들기, 영상 만들기를 주인 등급으로 내리고, 사용자가 만든 에이전트와 관리자 등록, 플러그인 전문 에이전트도 첫 로그인과 같은 기본 도구로 만든다. 실행 공간 도구가 켜진 에이전트의 주인 바꾸기 거절을 없앤다.

**범위 외**: 그룹 공개 전용 공간(`sandboxOwner` 의 그룹 키, `PRIVATE_ONLY_TOOLSETS` 변경)은 PR2 다. 기존 에이전트 한 번 켜기는 phase 02, 화면은 phase 03 이다.

## 컨텍스트

**요구사항**: REQ1, REQ2, REQ3, REQ5

**근거 문서**: `docs/features/agent/open-agent-tools/spec.md`, `docs/features/agent/open-agent-tools/design.md` 의 "PR1 주인 등급과 기본 켜기", `docs/adr/ADR-20261203-open-tool-tiers.md`

- 등급 판정은 `backend/src/main/java/com/bifos/assistant/agent/domain/AgentToolPolicy.java` 의 `OWNER_TOOLSETS` 와 `ADMIN_TOOLSETS` 가 갖는다. `mayEdit` 와 화면의 `tier` 는 이 표에서 나온다.
- 기본 도구 쓰기는 `AgentDefaultToolsets.apply(agent, defaults)` 다. 실행 공간을 못 쓰면 실행 공간 도구만 빼고 쓴다. 첫 로그인(`FirstAgentCreator`)이 커밋 뒤 백그라운드 작업(`BackgroundTasks`)으로 부른다.
- 사용자 만들기는 `AgentLifecycleService.create(CurrentUser, String, AgentVisibility)`, 전문 에이전트는 `create(CurrentUser, AgentIntroduction, AgentVisibility)` 를 거쳐 `SpecialistAgentCreator.create` 가 붙이기 전에 `toolsets.apply` 를 부른다.
- 주인 바꾸기 거절은 `AgentLifecycleService.requireOwnerChangeSafe` 이고 `AgentAdminService.update`, `AgentUserPurge.transferGroupAgents` 가 부른다.

## 의도 메모

- 사용자 만들기는 첫 로그인처럼 커밋 뒤 백그라운드로 켠다. 만들기 응답이 Hermes 쓰기를 기다리지 않고, 실패해도 만들기는 성공한다(REQ1).
- 전문 에이전트는 붙이기 전에 같은 요청 안에서 켠다. 대시보드가 붙일 때의 셸 설정으로 스킬 설치를 정하기 때문이다. 그래서 전문 에이전트 경로의 만들기는 백그라운드 켜기를 걸지 않는다. 셸이 필요한 플러그인은 운영 목록과 상관없이 `SHELL_TOOLSETS` 를 더한다.
- 기본 켜기는 `provisionAgent` 가 아니라 공개 `create(CurrentUser, String, AgentVisibility)` 에만 건다. 전문 에이전트 경로가 두 번 켜지 않게 한다.
- 새로 만든 비기본 에이전트에는 `image_gen` 다시 시도 표시를 남기지 않는다. 표시는 지금처럼 첫 로그인의 기본 비서만 남긴다(스펙 REQ1 의 "주인이 켜기 전까지 꺼져 있다").
- 비밀값 요청 스킬 판정(`AgentToolService.write`, `AgentDefaultToolsets.allowedFor`)을 셸 계열로 좁힌다. 그 값에 닿는 것은 셸 계열이고, 그림과 동영상 만들기는 스킬과 상관없이 켜는 설계와 맞춘다.
- 주인 바꾸기의 다시 저장은 거절될 수 있는 검사(`runtimeSetting.apply`, 주소 바꾸기)를 모두 마친 뒤 저장 바로 앞에서 부른다. 앞에서 쓰고 뒤 검사가 되돌리면 옛 주인의 에이전트가 새 주인의 공간을 본다. 커밋 자체가 실패하는 드문 경우는 감당한다.
- 주인 바꾸기의 다시 저장은 `AgentDefaultToolsets.reapplySandbox(agent, false)` 를 쓴다. plugin 은 도구 목록을 쓸 때 실행 공간 설정(스킬 마운트 포함)을 새 `sandbox_owner` 로 다시 쓰므로 스크립트 스킬을 따로 게시하지 않는다. 정책 밖이라 다시 쓰지 못하면(`UNLISTED_KEPT`) 주인 바꾸기를 거절한다.

## 작업 항목

### 1. `AgentToolPolicy` 등급 표

`terminal`, `file`, `code_execution`, `image_gen`, `video_gen` 을 `OWNER_TOOLSETS` 로 옮긴다. `ADMIN_TOOLSETS` 에는 `tts`, `browser`, `computer_use`, `cronjob`, `homeassistant`, `spotify`, `discord`, `session_search` 가 남는다. 상수 `FILE`, `CODE_EXECUTION`, `VIDEO_GEN` 과 셸 계열 판정 `isShellToolset` 을 둔다.

### 2. 만들기 경로의 기본 도구

- `AgentLifecycleService.create(CurrentUser, String, AgentVisibility)`: 커밋 뒤 `BackgroundTasks` 로 `AgentDefaultToolsets.apply(agent, peopleProperties.defaultToolsets())`.
- `AgentAdminService.create`: 같은 방식.
- `SpecialistAgentCreator.create`: `apply(agent, 기본 도구 ∪ (needsShell ? SHELL_TOOLSETS : []))`.
- `application.yml` 의 `assistant.people.default-toolsets` 를 `web`, `vision`, `todo`, `clarify`, `skills`, `delegation`, `terminal`, `file`, `code_execution`, `image_gen`, `video_gen` 으로 바꾼다.

### 3. 주인 바꾸기

`requireOwnerChangeSafe` 와 `AGENT_OWNER_CHANGE_REQUIRES_SHELL_OFF` 를 지운다. `AgentLifecycleService.rewriteSandboxForOwner(agent)` 를 두고 `AgentAdminService.update`, `AgentUserPurge.transferGroupAgents` 가 주인을 바꾼 뒤 같은 트랜잭션 안에서 부른다.

### 4. 테스트

- `AgentToolPolicyTest`: `MEMBER` 주인이 다섯 도구를 켜고 끔, 주인 아닌 `MEMBER` 거절, 남은 관리자 등급 거절.
- `AgentLifecycleServiceTest`: 만들기 뒤 기본 도구 적용, 실행 공간 거절 때 나머지만 켬.
- `AgentAdminServiceTest`: 등록 뒤 기본 도구 적용, 주인 바꾸기 때만 다시 저장을 부름.
- `AgentApiBaseUrlUpdateTest`: 셸이나 사진 계열만 켜진 에이전트의 주인 바꾸기가 새 키로 다시 저장, 정책 밖이면 거절.
- `AgentToolServiceTest`: 비밀값 요청 스킬이 있어도 그림 만들기는 켠다.
- `SpecialistAgentCreatorTest`: 기본 도구와 셸이 함께 켜짐.

## 검증

```bash
cd backend && orch slot heavy -- ./gradlew test --tests 'com.bifos.assistant.agent.*' --tests 'com.bifos.assistant.connector.SpecialistAgentCreatorTest' --tests 'com.bifos.assistant.people.FirstAgentCreatorTest' --tests 'com.bifos.assistant.quality.application.EvaluationUserServiceTest' --tests 'com.bifos.assistant.admin.quality.QualityAdminControllerTest'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/agent/domain/AgentToolPolicy.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/agent/application/AgentLifecycleService.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/admin/agent/application/AgentAdminService.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/agent/application/AgentUserPurge.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/connection/application/SpecialistAgentCreator.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/shared/error/ErrorCode.java` | 수정 |
| `backend/src/main/resources/application.yml` | 수정 |
| `backend/src/test/java/com/bifos/assistant/agent/AgentToolPolicyTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/agent/AgentLifecycleServiceTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/agent/AgentAdminServiceTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/SpecialistAgentCreatorTest.java` | 수정 |
