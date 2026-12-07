# Phase 02. Control Plane 이 단계를 읽어 목록 응답에 넣고 범주 목록을 둔다

**Execution profile**: standard

## 목표

`GET /api/v1/use-cases` 의 카드마다 `steps` 가 있다. 서버 범주 목록 상수와 웹 범주 표가 같은 목록이다.

**범위 외**: 템플릿 글(phase 3), 상세 창과 `startText`(PR2).

## 컨텍스트

**요구사항**: REQ5

**근거 문서**: `docs/features/agent/task-catalog/design.md` 의 "템플릿 선언의 단계(PR1)", `contracts/README.md`

- 계약 먼저: `contracts/control-plane/chat.yaml` 의 `UseCaseCard` 에 `steps`(문자열 배열), 변경 조각 `contracts/changes/task-catalog-pr1.minor.md`.
- `ConnectorUseCase`(`backend/core/.../hermes/application/dto/ConnectorUseCase.java`) 에 `List<String> steps` 를 더한다. `read` 는 칸이 없으면 빈 목록, 규칙에 어긋나면 그 사례만 뺀다.
- `UseCases.loadGeneral` 은 같은 규칙을 어기면 기동을 멈춘다. `UseCaseCard` 에 `steps`.
- 범주 상수 `UseCaseCategories`(`usecase.domain`, application 바로 아래에는 빈만 둔다)는 웹 `USE_CASE_CATEGORIES` 의 id 목록과 같다. 서버는 PR3 의 제안 검사에서 쓴다.
- 웹 범주 표에 `travel`(여행), `life`(생활과 서류), `health`(건강)를 더한다. 설계는 이것을 PR2 에 두었지만, 이 PR 의 새 템플릿이 그 범주를 쓰므로 `test/repo/use-case-looks.test.ts` 가 통과하려면 웹 표가 함께 있어야 한다. 칩 이름과 모양만 더하고 화면 흐름은 바꾸지 않는다.

## 작업 항목

### 1. 계약과 변경 조각

### 2. `ConnectorUseCase`, `UseCaseCard`, `UseCases` 와 생성 자리(테스트 포함)

### 3. `UseCaseCategories` 와 웹 범주 표(`web/src/lib/use-cases.ts`, `web/src/components/use-cases/use-case-look.tsx`)

### 4. 테스트

- `backend/core/src/test/java/com/bifos/assistant/hermes/HttpHermesConnectorClientTest.java`: 단계가 읽히고, 칸이 없으면 빈 목록, 1개나 5개면 그 사례만 빠진다.
- `backend/core/src/test/java/com/bifos/assistant/usecase/application/UseCasesStepsTest.java`(새): `loadGeneral` 의 모든 사례가 단계 2개에서 4개다.
- `backend/app/src/test/java/com/bifos/assistant/usecase/UseCaseControllerTest.java`: 응답 카드에 `steps`.
- `test/repo/use-case-looks.test.ts`: 배포하는 모든 템플릿이 단계를 2개 이상 갖고, 서버 범주 상수와 웹 범주 표가 같다.

## 검증

```bash
cd backend && orch slot heavy -- ./gradlew :core:test --tests '*HttpHermesConnectorClientTest' --tests '*UseCases*' :app:test --tests '*UseCaseControllerTest' --tests '*ContractPathsTest'
node --test test/repo/use-case-looks.test.ts
pnpm --dir web test:browser use-cases.spec.ts
pnpm --dir web contracts:lint
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `contracts/control-plane/chat.yaml` | 수정 |
| `contracts/changes/task-catalog-pr1.minor.md` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/hermes/application/dto/ConnectorUseCase.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/usecase/application/UseCases.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/usecase/domain/UseCaseCategories.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/usecase/application/dto/UseCaseCard.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/hermes/HttpHermesConnectorClientTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/usecase/application/UseCasesStepsTest.java` | 신규 |
| `backend/app/src/test/java/com/bifos/assistant/usecase/UseCaseControllerTest.java` | 수정 |
| `web/src/lib/use-cases.ts` | 수정 |
| `web/src/components/use-cases/use-case-look.tsx` | 수정 |
| `test/repo/use-case-looks.test.ts` | 수정 |
