# Phase 02. Control Plane 의 사례 해석과 `GET /api/v1/use-cases`

**Execution profile**: standard

## 목표

카탈로그의 `use_cases` 를 읽고, 플러그인이 필요 없는 사례와 함께 요청자의 위·아래 묶음을 주는 API 를 만든다.

**범위 외**: 웹 화면(PR1b 뒤), 저절로 붙이기(phase 3).

## 컨텍스트

**요구사항**: REQ5

**근거 문서**: `docs/features/single-chat-ui/design.md` 의 「사용 사례」 표(위 `available`, 아래 `connectable`)와 DECISION12

- 카탈로그 한 항목은 `backend/src/main/java/com/bifos/assistant/hermes/application/dto/ConnectorManifest.java` 레코드이고 `hermes/infra/ConnectorCatalogDecoder.read` 가 만든다. 새 칸은 레코드 끝에 더하고, 지금처럼 새 칸을 모르는 기존 생성자 하나를 더한다(그 파일의 「사건 감지 선언을 모르는 기존 생성자」 와 같은 꼴). 칸 하나를 읽는 방식은 `ConnectorEventWatch.read` 를 따른다.
- 묶음 판정은 `connector/action/application/ConnectorAttachRequester.request` 와 같은 기준이다. `ConnectorConnectionService.catalog(user)` 의 `ConnectorSummary`(상태, `bindings`, 이번에 더하는 `useCases`)를 한 번 읽고, `AgentService.readableBy(user)`(켜지고 지우지 않은 쓸 수 있는 에이전트), `PrimaryAgents.of(user)`(기본 비서)를 쓴다.
- **PR1b 와 같은 자리를 쓴다.** PR1b 계획(브랜치 `jon890/single-chat-pr1b`)의 phase 5 도 `usecase` 패키지의 `UseCases`, `UseCaseController`, `general.json`, `UseCaseControllerTest` 를 만든다. 이름과 응답 모양을 그것과 맞춘다. 응답은 `{available: Card[], connectable: Card[]}` 이고 카드는 `{connectorId, connectorTitle, id, title, prompt, description}` 이며 일반 사례는 `connectorId`, `connectorTitle` 이 null 이다. PR1b 가 먼저 머지되면 main 을 합칠 때 그 클래스를 넓히고, 이 PR 이 먼저 머지되면 PR1b 가 0번 항목을 빼도록 코디네이터에게 알린다.
- 새 최상위 패키지 `usecase` 는 층 순서에서 `connector` 바로 뒤, `task` 앞이다(`backend/src/test/java/com/bifos/assistant/architecture/TopLevelPackageOrder.java` 의 `ORDER`). 역할은 `application`, `presentation` 만 둔다.

## 의도 메모

- 플러그인이 필요 없는 사례를 DB 나 설정에 두는 안은 버렸다(spec DECISION36, 관리자 편집 없음). 자원 파일 하나다.
- 위 묶음의 판정에 바인딩 상태 `READY` 를 넣는다. 반영 중인 바인딩은 「시작하기」 가 바로 성공하지 않는다.

## 작업 항목

### 1. `hermes` 의 해석

- `hermes/application/dto/ConnectorUseCase.java`(신규): `record ConnectorUseCase(String id, String title, String prompt, String description)` 와 `static List<ConnectorUseCase> read(JsonNode node)`. 배열이 아니면 빈 목록, 항목의 `id`·`title`·`prompt` 가 비었거나 문자열이 아니면 그 항목만 뺀다. 길이 검사는 대시보드가 했으므로 다시 하지 않는다.
- `ConnectorManifest` 에 `List<ConnectorUseCase> useCases` 를 끝 칸으로 더하고(null 이면 빈 목록), 지금 정규 생성자와 같은 인자의 「사용 사례를 모르는 기존 생성자」 를 더한다.
- `ConnectorCatalogDecoder.read` 가 `ConnectorUseCase.read(item.get("use_cases"))` 를 넘긴다.
- `backend/src/test/java/com/bifos/assistant/hermes/HttpHermesConnectorClientTest.java` 에 카탈로그의 `use_cases` 가 순서대로 읽히고, 칸이 없으면 빈 목록이며, 틀린 항목만 빠지는 사례를 더한다.

### 2. `usecase` 패키지(신규)

- `backend/src/main/resources/use-cases/general.json`: 플러그인이 필요 없는 사례 배열. 칸은 플러그인 선언과 같다(`id`, `title`, `prompt`, `description`). 4~6개. 기본 비서의 웹 검색, 글 다듬기, 예약 작업처럼 글 하나로 연결 없이 바로 되는 일이다. 사진이 있어야 하는 일은 「시작하기」 가 글만 보내므로 두지 않는다.
- `connector/connection/application/dto/ConnectorSummary.java` 에 `List<ConnectorUseCase> useCases` 를 끝 칸으로 더하고(null 이면 빈 목록) 지금 정규 생성자와 같은 인자의 생성자를 하나 더한다. `ConnectorConnectionService.catalog` 가 `manifest.useCases()` 를 넘긴다.
- `usecase/application/UseCases.java`: 기동 때 자원 파일을 읽어 둔다. 읽지 못하거나 칸이 틀리면 기동을 멈춘다(품질 묶음 파일과 같은 방식). `UseCaseBoard board(CurrentUser user)`. 위에는 일반 사례 전부, 그리고 카탈로그에 있고(`available`) 상태 `READY` 이며 기본 비서가 아닌 쓸 수 있는 에이전트에 `READY` 이고 재시작 대기가 아닌 바인딩이 있는 플러그인의 사례를 넣는다. 아래에는 나머지 카탈로그 플러그인의 사례를 넣는다. 카탈로그 순서, 선언 순서를 지킨다. 카드마다 플러그인 번호와 이름(일반 사례는 null)을 붙인다.
- `usecase/application/dto/UseCaseBoard.java`, `UseCaseCard.java`: `record UseCaseBoard(List<UseCaseCard> available, List<UseCaseCard> connectable)`, `record UseCaseCard(String connectorId, String connectorTitle, String id, String title, String prompt, String description)`.
- `usecase/presentation/UseCaseController.java`: `GET /api/v1/use-cases` 가 `CurrentUserProvider.require()` 로 요청자를 정해 그대로 돌려준다.
- `TopLevelPackageOrder.ORDER` 에 `"usecase"` 를 `"connector"` 다음에 더하고, `backend/docs/code-architecture.md` 의 최상위 패키지 표에 한 줄을 더한다.

### 3. 이 phase 를 검증하는 `backend/src/test/java/com/bifos/assistant/usecase/UseCaseControllerTest.java`(신규)

`@BackendIntegrationTest`. 카탈로그는 `HermesConnectorClient.readCatalog` 대역으로 사례가 있는 플러그인 넷을 낸다(`SpecialistAgentCreatorTest` 의 준비와 같은 방식). 사례:

- 연결이 없으면 위에는 일반 사례만, 아래에 네 플러그인의 사례가 있다
- 전문 에이전트에 `READY` 로 붙은 연결의 사례는 위에 있다
- 기본 비서에만 붙은 연결의 사례는 아래에 있다(DECISION12)
- 연결이 `PENDING`(다시 연결 필요)인 플러그인, 붙은 에이전트가 꺼진 플러그인, 바인딩이 `PENDING` 이거나 재시작 대기인 플러그인의 사례는 아래에 있다
- HTTP 로 `GET /api/v1/use-cases` 를 부르면 같은 묶음이 오고 로그인하지 않으면 401 이다

## 검증

```bash
cd backend && ./gradlew test --tests '*UseCaseControllerTest' --tests '*HttpHermesConnectorClientTest' --tests '*TopLevelPackageOrderTest' --tests '*ArchitectureRulesTest'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/hermes/application/dto/ConnectorUseCase.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/hermes/application/dto/ConnectorManifest.java` | 수정 (사례 칸) |
| `backend/src/main/java/com/bifos/assistant/hermes/infra/ConnectorCatalogDecoder.java` | 수정 (사례 읽기) |
| `backend/src/main/resources/use-cases/general.json` | 신규 |
| `backend/src/main/java/com/bifos/assistant/usecase/application/UseCases.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/connector/connection/application/dto/ConnectorSummary.java` | 수정 (사례 칸) |
| `backend/src/main/java/com/bifos/assistant/connector/connection/application/ConnectorConnectionService.java` | 수정 (요약에 사례) |
| `backend/src/main/java/com/bifos/assistant/usecase/application/dto/UseCaseBoard.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/usecase/application/dto/UseCaseCard.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/usecase/presentation/UseCaseController.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/architecture/TopLevelPackageOrder.java` | 수정 (`usecase`) |
| `backend/docs/code-architecture.md` | 수정 (최상위 패키지 표) |
| `backend/src/test/java/com/bifos/assistant/usecase/UseCaseControllerTest.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/hermes/HttpHermesConnectorClientTest.java` | 수정 (사례 해석) |
