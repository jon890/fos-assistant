# Phase 03. 연결이 준비되면 전문 에이전트를 만들어 붙이기

**Execution profile**: standard

## 목표

값 등록, 「연결 다시 확인」, 단추 연결의 돌아오기가 끝나 연결이 `READY` 이고 붙은 에이전트가 없으면 「<서비스> 담당」 전문 에이전트를 만들어 붙이고, 앞의 두 응답에 그 결과를 넣는다.

**범위 외**: 화면(phase 4), 떼기. 이미 붙은 연결은 건드리지 않는다.

## 컨텍스트

**요구사항**: REQ5

**근거 문서**: `docs/features/single-chat-ui/design.md` 의 「연결할 때 저절로 붙이기(PR2)」 표

- 만들기는 `connector/connection/application/SpecialistAgentCreator.create(user, connectorId, introduction, false)` 다. 실패하면 스스로 거둔다.
- 이름과 소개의 기본값은 지금 `connector/action/application/ConnectorAttachRequester.specialistName` 과 `ConnectorAttachRunner.introduction`(아이콘 🤖)에 있다. `action` 은 `connection` 위 하위 기능이라 `connection` 이 부를 수 없으므로 둘을 `connection/application/SpecialistIntroductions.java`(신규)로 옮기고 두 `action` 클래스가 그것을 부른다. 동작은 바꾸지 않는다.
- 세 길의 진입점은 `connection/presentation/ConnectorConnectionController` 의 `register`, `check` 와 `oauth/presentation/ConnectorOAuthController.complete`(결과 `CONNECTED` 일 때)다. 서비스(`ConnectorConnectionService.register`, `check`, `store`)가 아니라 컨트롤러에서 부른다. 서비스를 직접 부르는 기존 테스트와 다른 호출자(단추 연결의 `ConnectorOAuthFlows`)가 에이전트를 만들지 않게 하려는 것이다.

## 의도 메모

- `?agent=` 로 에이전트 화면에서 온 연결도 새 전문 에이전트를 만든다. 그 에이전트에 저절로 붙이면 셸·파일 도구 경고 창(`BindConfirm`)을 건너뛴다. 그 에이전트에 쓰려면 에이전트 상세의 붙이기를 쓴다.
- JVM 잠금은 저절로 붙이기끼리만 줄 세운다. 승인 카드의 만들기(`ConnectorAttachRunner`)나 화면의 「다시 만들기」(`SpecialistAgentController`)와 거의 같이 돌면 드물게 전문 에이전트가 둘 생길 수 있다. 사용자가 하나를 지우면 되는 일이라 받아들이고 PR 본문에 남긴다.
- 「처음 `READY`」 를 상태 전이로 보지 않고 붙은 바인딩이 없는지로 본다. 다시 확인해도 이미 붙었으면 아무것도 하지 않아 같은 결과다.

## 작업 항목

### 1. `connection/domain/SpecialistIntroductions.java`(신규)와 두 `action` 클래스

`static String name(String connectorTitle)`, `static AgentIntroduction introduction(String agentName, String connectorTitle)`(그 이름, 「<서비스> 일을 맡아요」, 🤖, 소개 상한을 넘으면 소개 없음). 승인 카드는 이름을 카드 인자에서 받으므로 두 인자 꼴을 지킨다. `ConnectorAttachRequester.specialistName` 과 `ConnectorAttachRunner.introduction` 은 이것을 부른다(테스트가 부르는 이름은 남겨도 된다).

### 2. `SpecialistAgentCreator.createIfUnbound`

`connection/application` 직하는 클래스 수 상한(25)에 닿아 새 클래스를 두지 않고 만들기를 갖는 `SpecialistAgentCreator` 에 `AutoSpecialistResult createIfUnbound(CurrentUser user, String connectorId)` 를 더한다(design DECISION33). 이름 기본값 `SpecialistIntroductions` 는 값 함수라 `connection/domain` 에 둔다.

1. 사용자와 플러그인마다 JVM 잠금(`ConcurrentHashMap<String, ReentrantLock>` 의 `computeIfAbsent`) 안에서 한다
2. 잠금 안에서 연결과 바인딩을 다시 읽는다. `READY` 가 아니면 `SKIPPED`(`NOT_READY`), 바인딩이 하나라도 있으면 `SKIPPED`(`ALREADY_BOUND`) 다. 기본 비서에만 붙은 배포 전 연결도 여기서 건너뛴다
3. 카탈로그에서 이름을 찾아 `SpecialistAgentCreator.create` 를 부른다. 성공하면 `ATTACHED` 와 새 에이전트의 번호, 이름이다
4. `ApiException` 이면 `FAILED` 와 그 오류 코드 이름, 그 밖의 `RuntimeException` 이면 `FAILED`(`CONNECTOR_OPERATION_FAILED`)와 경고 로그다. 연결은 `READY` 그대로다

`AutoSpecialistResult` 는 `connection/application/dto/` 의 `record AutoSpecialistResult(Status status, String agentCode, String agentName, String reason)` 이고 `Status` 는 `ATTACHED`, `SKIPPED`, `FAILED` 다.

### 3. 응답

- `ConnectionDtos.ConnectionView` 에 `AutoSpecialistView autoSpecialist`(null 이면 Jackson 이 그대로 null 을 낸다)를 끝 칸으로 더한다. `from(ConnectionSnapshot)` 은 null 을 넣고 `from(ConnectionSnapshot, AutoSpecialistResult)` 를 더한다. `AutoSpecialistView(String status, String agentCode, String agentName, String reason)`
- `ConnectorConnectionController.register`, `check` 는 서비스가 돌려준 뒤 `createIfUnbound` 를 부르고, `ATTACHED` 면 `connections.read` 로 바인딩을 다시 읽어 응답에 넣는다
- `ConnectorOAuthController.complete` 는 결과가 `CONNECTED` 이면 `createIfUnbound` 를 부르고 결과를 버린다. 실패 까닭은 `ConnectorAutoSpecialist` 의 로그에만 남는다. 응답 모양은 바꾸지 않는다(설계 「연결할 때 저절로 붙이기」 의 단추 연결 문단)

### 4. 이 phase 를 검증하는 `backend/src/test/java/com/bifos/assistant/connector/ConnectorAutoSpecialistTest.java`(신규)

`SpecialistAgentCreatorTest` 와 같은 준비다. 사례:

- 붙은 곳이 없는 `READY` 연결이면 「검사용 메모 담당」, 「검사용 메모 일을 맡아요」, 🤖 의 비공개 에이전트를 만들고 붙여 `ATTACHED` 다
- 이미 전문 에이전트에 붙었으면 `SKIPPED` 이고 에이전트 수가 그대로다
- 기본 비서에만 붙었으면 `SKIPPED` 이고 에이전트 수가 그대로다
- 에이전트 수 상한에 닿았으면 `FAILED`(`AGENT_LIMIT_REACHED`)이고 연결은 `READY` 다
- 두 스레드가 같은 연결로 함께 부르면 에이전트가 하나만 생기고 하나는 `ATTACHED`, 하나는 `SKIPPED` 다
- `POST /api/v1/connections/{id}` 로 등록하면 응답의 `autoSpecialist.status` 가 `ATTACHED` 이고 `bindings` 에 새 에이전트가 있다. `POST .../check` 도 같다(`ConnectorConnectionControllerTest` 의 HTTP 준비를 따른다)
- 등록으로 붙인 뒤 바인딩이 `READY` 가 되면 `GET /api/v1/use-cases` 의 위 묶음에 그 플러그인의 사례가 있다(spec REQ5 의 「그 사례가 위 묶음으로 올라간다」)

`ConnectorOAuthCompleteAutoSpecialistTest`(컨트롤러 단위)에 사례를 둔다. 단추 연결이 `CONNECTED` 로 끝나면 「<서비스> 담당」 바인딩이 생긴다. 붙이기가 실패해도 결과는 `CONNECTED` 그대로다. `CONNECTED` 가 아니면 에이전트를 만들지 않는다.

`ConnectorConnectionControllerTest` 와 `ConnectorOAuthFlowTest` 가 등록과 단추 연결 뒤 바인딩이 없다고 가정한 곳이 있으면 새 동작에 맞게 고친다. `ConnectorAttachRequesterTest`, `ConnectorAttachRunnerTest` 는 이름 옮기기 뒤에도 그대로 통과해야 한다.

## 검증

```bash
cd backend && ./gradlew test --tests '*ConnectorAutoSpecialistTest' --tests '*ConnectorConnectionControllerTest' --tests '*ConnectorOAuthFlowTest' --tests '*ConnectorAttachRunnerTest' --tests '*SpecialistAgentCreatorTest' --tests '*ArchitectureRulesTest'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/connector/connection/domain/SpecialistIntroductions.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/connector/connection/application/SpecialistAgentCreator.java` | 수정 (`createIfUnbound`) |
| `backend/src/main/java/com/bifos/assistant/connector/connection/application/ConnectorListings.java` | 수정 (링크의 에이전트 번호 삭제, spec DECISION53) |
| `backend/src/main/java/com/bifos/assistant/mcp/application/port/ConnectorListing.java` | 수정 (주석) |
| `backend/src/test/java/com/bifos/assistant/connector/connection/application/ConnectorListingsTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/ConnectorOAuthCompleteAutoSpecialistTest.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/connector/connection/application/dto/AutoSpecialistResult.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/connector/action/application/ConnectorAttachRequester.java` | 수정 (이름 기본값을 옮긴 곳에서 읽음) |
| `backend/src/main/java/com/bifos/assistant/connector/action/application/ConnectorAttachRunner.java` | 수정 (소개 기본값을 옮긴 곳에서 읽음) |
| `backend/src/main/java/com/bifos/assistant/connector/connection/presentation/ConnectionDtos.java` | 수정 (`autoSpecialist`) |
| `backend/src/main/java/com/bifos/assistant/connector/connection/presentation/ConnectorConnectionController.java` | 수정 (등록과 확인 뒤 붙이기) |
| `backend/src/main/java/com/bifos/assistant/connector/oauth/presentation/ConnectorOAuthController.java` | 수정 (연결 뒤 붙이기) |
| `backend/src/test/java/com/bifos/assistant/connector/ConnectorAutoSpecialistTest.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/connector/ConnectorConnectionControllerTest.java` | 수정 (등록 뒤 바인딩) |
