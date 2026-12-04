# Phase 01. 관리자용 에이전트 응답에 주인의 기본 비서 표시를 더한다

**Execution profile**: standard

## 목표

관리자 영역이 다른 사용자의 비서를 알아보도록 `GET /api/v1/admin/agents` 목록과 수정 응답의 `AdminAgentView` 에 `primary`(불린)를 더한다.

**범위 외**: 웹이 이 칸을 읽는 것은 phase 03 이 한다.

## 컨텍스트

**요구사항**: REQ7(관리자가 다른 사용자의 비서를 열어도 살구빛이고 고르기가 없다, 스펙 DECISION24)

**근거 문서**: `docs/features/chat/assistant-presence/spec.md`, `docs/features/chat/assistant-presence/design.md` 의 "관리자 응답의 비서 표시(PR2)"

- 판정은 `backend/src/main/java/com/bifos/assistant/agent/application/PrimaryAgents.java` 가 갖는다. 지금 `of(CurrentUser)` 는 요청자의 메일로 허용 목록의 기본 profile 을 읽고(`ReservedProfileNames.profileOf`) 그 profile 을 가리키며 주인이 요청자인 에이전트를 돌려준다.
- `primary` 의 뜻은 "이 에이전트가 주인의 기본 비서다" 다. 주인(`ownerUserId`)이 있고, 에이전트의 `hermesProfile` 이 그 주인의 허용 목록 기본 profile 과 같으면 참이다. 주인을 다른 사용자로 바꾼 옛 비서는 새 주인의 profile 과 다르므로 거짓이다.
- 포트 `agent/application/port/ReservedProfileNames.java` 의 구현은 `people/application/AllowedPersonProfileNames.java` 하나다(테스트는 `mock` 으로 대신한다). `agent` 는 `people` 을 직접 읽지 못한다(ADR-20261202 / package-layer-direction).
- 사용자 번호에서 허용 목록 줄로 가는 join 은 `people/infra/AllowedPersonRepository.findAdminToTakeOver` 의 `p.email = lower(trim(u.email)) and p.enabled = true` 를 따른다.
- `AgentAdminController` 를 `new` 로 만드는 테스트는 `AgentProactiveCheckWritesAdminTest`, `AgentApiBaseUrlUpdateTest` 둘이다. 생성자 인자를 더하면 둘 다 고친다.

## 의도 메모

- 목록은 에이전트마다 허용 목록을 조회하지 않는다. 주인 번호를 모아 한 번 읽은 표로 판정한다.
- 만들기 응답은 늘 거짓이다(설계 "책임과 경계"). 만들기 요청이 허용 목록의 profile 을 받지 않기 때문이다.
- 버린 안: profile 이름이 허용 목록의 누군가 것인지만 보기(`reservedByPerson`). 주인을 바꾼 옛 비서도 참이 된다.

## 작업 항목

### 1. `ReservedProfileNames` 에 여러 사용자의 기본 profile 을 읽는 입구를 더한다

`Map<Long, String> profilesOfUsers(Collection<Long> userIds)` 를 더한다. 값은 사용자 번호에서 켜진 허용 목록 줄의 `hermesProfile` 로 가는 표다. 빈 입력이면 조회하지 않고 빈 표다.

### 2. `AllowedPersonRepository` 와 `AllowedPersonProfileNames`

`AllowedPersonRepository` 에 `AppUser u, AllowedPerson p` join 으로 `u.id in :userIds` 인 사용자의 번호와 `p.hermesProfile` 을 읽는 질의(`findProfilesOfUsers`)를 더하고, `AllowedPersonProfileNames.profilesOfUsers` 가 그것으로 표를 만든다.

### 3. `PrimaryAgents` 에 주인 기준 판정을 더한다

`Set<Long> ownersPrimaryIds(Collection<Agent> agents)`: 주인 번호를 모아 `profilesOfUsers` 를 한 번 부르고, 주인의 profile 과 `hermesProfile` 이 같은 에이전트의 id 집합을 돌려준다. 주인이 없는 에이전트는 들지 않는다.

### 4. `AgentAdminDtos.AdminAgentView` 와 `AgentAdminController`

- `AdminAgentView` 끝에 `boolean primary` 를 더하고 Javadoc 에 뜻(주인 기준)을 적는다. `from(Agent)` 은 거짓, `list(...)` 와 `from(agent, connectorRemoved, primary)` 가 채운다.
- 컨트롤러는 `PrimaryAgents` 를 받아 목록은 `ownersPrimaryIds(listed)` 를, 수정 응답은 `ownersPrimaryIds(List.of(updated))` 를 넘긴다.

### 5. 테스트

- 새 `backend/src/test/java/com/bifos/assistant/agent/AdminAgentPrimaryTest.java`(`@BackendIntegrationTest`, H2): 허용 목록 줄과 사용자를 만들고 `PrimaryAgents.ownersPrimaryIds` 로 기본 비서는 들고, 같은 주인의 전문 에이전트, 주인 없는 에이전트, 주인을 다른 사용자로 바꾼 옛 비서, 허용 목록이 꺼진 사람의 비서는 들지 않는지 본다. 만든 줄은 테스트가 지운다.
- 같은 테스트에서 `ReservedProfileNames` 를 감싼 세는 대역으로 `PrimaryAgents` 를 직접 만들어, 에이전트 여럿의 목록에서 `profilesOfUsers` 가 한 번만 불리는지 본다.
- `AgentApiBaseUrlUpdateTest`: 생성자에 `mock(PrimaryAgents.class)` 를 넘긴다.
- `AgentProactiveCheckWritesAdminTest`: 실제 `new PrimaryAgents(agents, reservedProfileNames)`(포트는 `mock`)를 넘긴다. 만들기 응답은 `$.primary` 가 `false`, 목록은 포트가 주인의 profile 을 `career` 로 돌려줄 때 `$[0].primary` 가 `true`, 수정 응답도 같은 조건에서 `$.primary` 가 `true` 인지 값까지 본다. 컨트롤러가 판정을 넘기지 않게 되돌리면 실패한다.

## 검증

```bash
cd backend && HEAVY_SLOTS=2 orch slot heavy -- ./gradlew test --tests 'com.bifos.assistant.agent.AdminAgentPrimaryTest' --tests 'com.bifos.assistant.agent.AgentProactiveCheckWritesAdminTest' --tests 'com.bifos.assistant.agent.AgentApiBaseUrlUpdateTest' --tests 'com.bifos.assistant.people.AgentPortsWiringTest'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/agent/application/port/ReservedProfileNames.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/people/application/AllowedPersonProfileNames.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/people/infra/AllowedPersonRepository.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/agent/application/PrimaryAgents.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/admin/agent/presentation/AgentAdminDtos.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/admin/agent/presentation/AgentAdminController.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/agent/AdminAgentPrimaryTest.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/agent/AgentProactiveCheckWritesAdminTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/agent/AgentApiBaseUrlUpdateTest.java` | 수정 |
