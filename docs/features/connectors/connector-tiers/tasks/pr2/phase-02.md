# Phase 02. Control Plane 이 tier 를 연결 목록에 넣고 사용 사례에서 실험 사례를 뺀다

**Execution profile**: standard

## 목표

`ConnectorAppearance` 에 `tier` 를 더하고 연결 목록 응답과 `UseCases.board` 에 쓴다.

**범위 외**: 도구 정책, 바인딩 설치, MCP 도구, 승인 판정(설계 "책임과 경계"). 이 코드는 `tier` 를 읽지 않는다.

## 컨텍스트

**요구사항**: REQ2, REQ4, REQ5

**근거 문서**: `docs/features/connectors/connector-tiers/design.md` 의 "PR2 Control Plane"

`backend/src/main/java/com/bifos/assistant/hermes/application/dto/ConnectorAppearance.java` 의 `linkKind` 정규화 꼴을 따른다.

## 의도 메모

- enum 대신 정규화한 문자열과 `stable()`(설계 DECISION4).
- 카탈로그에서 빠진 연결은 `NONE` 이라 실험이다(REQ5).

## 작업 항목

### 1. `ConnectorAppearance`

정식 생성자에 `String tier` 를 마지막 칸으로 더하고 compact 생성자에서 `"stable"` 이 아니면 `"experimental"`. `boolean stable()`. 기존 5칸, 4칸, 2칸 생성자는 실험으로 남긴다.

### 2. `ConnectorAppearances.read`

`tier` 가 문자열이면 넘기고 아니면 null.

### 3. `ConnectionDtos.ConnectorView`

`String tier` 칸.

### 4. `UseCases.board`

`summary.available()` 다음에 `!summary.appearance().stable()` 이면 건너뛴다.

### 5. 테스트

- `ConnectorAppearancesTest`: `stable`, `experimental`, 없음, 모르는 값, 문자열 아님.
- `UseCaseControllerTest`: 실험 플러그인의 사례가 연결 여부와 관계없이 두 묶음에서 빠지고, 플러그인이 필요 없는 사례는 남는다. 기존 사례의 가짜 카탈로그는 `tier: stable` 로 둔다.
- `ConnectorAutoSpecialistTest` 의 사례 단언이 쓰는 카탈로그를 안정으로 둔다.
- 연결 목록 응답의 `tier` 와 카탈로그에서 빠진 연결이 실험인지 `ConnectorConnectionControllerTest` 가 본다.

### 6. 문서

`docs/features/chat/single-chat-ui/design.md` 의 "사용 사례(PR1, PR2)" 에 한 줄.

## 검증

```bash
cd backend && ./gradlew test --tests '*ConnectorAppearancesTest' --tests '*UseCaseControllerTest' --tests '*ConnectorAutoSpecialistTest' --tests '*ConnectorConnectionControllerTest'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/hermes/application/dto/ConnectorAppearance.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/hermes/infra/ConnectorAppearances.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/connection/presentation/ConnectionDtos.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/usecase/application/UseCases.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/hermes/infra/ConnectorAppearancesTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/usecase/UseCaseControllerTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/ConnectorAutoSpecialistTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/ConnectorConnectionControllerTest.java` | 수정 |
| `docs/features/chat/single-chat-ui/design.md` | 수정 |
