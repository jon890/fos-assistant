# Phase 01. 기본 비서의 빈 이름을 기본 이름으로 저장한다

**Execution profile**: standard

## 목표

기본 비서의 이름 칸을 비워 저장하면 이름이 "비서" 로 돌아가게 한다.

**범위 외**: 화면(phase 3), 비서 지시(phase 2).

## 컨텍스트

**요구사항**: REQ1

**근거 문서**: `docs/features/chat/agent-avatar/spec.md`, `docs/features/chat/agent-avatar/design.md` 의 "소개 바꾸기 API"

소개 바꾸기는 `AgentController.changeIntroduction` 이 `ChangeIntroductionRequest.toIntroduction()` 으로 `AgentIntroduction.of` 를 부른다. 기본 비서인지는 `PrimaryAgents.of(user)` 로 가린다(같은 컨트롤러의 `view` 가 이미 쓴다).

## 의도 메모

- `AgentIntroduction.of` 에 빈 이름을 허락하지 않는다. 연결 마법사와 전문 에이전트 만들기도 그 함수를 쓴다.

## 작업 항목

### 1. `backend/src/main/java/com/bifos/assistant/agent/presentation/AgentDtos.java`

`ChangeIntroductionRequest.toIntroduction(boolean primary)` 로 바꾼다. `primary` 이고 이름이 null 이거나 공백뿐이면 `AgentIntroduction.PRIMARY_NAME` 으로 판정한다.

### 2. `backend/src/main/java/com/bifos/assistant/agent/presentation/AgentController.java`

`changeIntroduction` 이 요청자의 기본 비서 code 와 경로의 code 를 비교해 `primary` 를 넘긴다.

### 3. `backend/src/test/java/com/bifos/assistant/agent/AgentControllerLifecycleTest.java`

기본 비서에 빈 이름을 보내면 `lifecycle.changeIntroduction` 이 이름 "비서" 로 불린다. 기본 비서가 아닌 에이전트에 빈 이름을 보내면 400 이다.

## 검증

```bash
cd backend && ./gradlew test --tests '*AgentControllerLifecycleTest' --tests '*AgentIntroduction*'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/agent/presentation/AgentDtos.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/agent/presentation/AgentController.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/agent/AgentControllerLifecycleTest.java` | 수정 |
