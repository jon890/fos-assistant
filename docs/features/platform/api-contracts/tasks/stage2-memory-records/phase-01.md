# Phase 01. 계약에서 응답 record 를 만드는 빌드와 기억 영역 적용

**Execution profile**: standard

## 목표

백엔드 빌드가 계약의 영역 파일에서 Java 응답 record 와 enum 을 만들고, 기억 영역의 컨트롤러가 그 record 를 돌려준다. 응답 모양의 원본을 계약 하나로 두려는 것이다.

**범위 외**: 백엔드 이미지의 build context(phase 02), 다른 영역의 2단계.

## 컨텍스트

- 방법은 `docs/features/platform/api-contracts/design.md` 의 "2단계: record DTO 생성 (REQ6)" 이 정한다.
- 영역 파일(`contracts/control-plane/memory.yaml`)은 진입 파일이 묶는 조각이라 `openapi`, `info` 줄이 없다. 생성기는 머리 줄을 붙인 사본을 읽어야 한다.
- 단순 이름 겹침은 `ArchitectureRules.SIMPLE_CLASS_NAMES_ARE_UNIQUE`(rule-78)가 잡는다. 도메인 `MemoryScope` 는 SERVICE 값이 더 있어 계약의 범위 enum 과 뜻이 다르다.
- 응답 검사 테스트(`MemoryResponseContractTest`, `McpKnowledgeToolTest`)가 응답이 계약과 같은지 이미 본다.

**요구사항**: REQ6

**근거 문서**: `docs/features/platform/api-contracts/spec.md`, `docs/features/platform/api-contracts/design.md`

## 의도 메모

- 요청 스키마는 만들지 않는다. 요청 record 는 Bean Validation 을 달아 직접 쓴다.
- `common` 생성 작업은 공용 스키마를 가리키는 첫 영역 PR 이 더한다.
- 생성 결과는 커밋하지 않는다.

## 작업 항목

### 1. 생성 빌드

- `backend/gradle/libs.versions.toml` 에 OpenAPI Generator 플러그인을 더한다.
- `backend/build.gradle.kts` 에 `contractModels(area)` 를 두고 core 프로젝트에서 `memory` 로 부른다. 복사 작업 `stageContract<영역>` 과 생성 작업 `generateContract<영역>` 을 만들고, 출력 폴더를 main source set 에 넣으며, Checkstyle 에서 생성 소스를 뺀다.
- `contracts/templates/java-record/model.mustache` 에 record 와 enum 템플릿을 둔다.

### 2. 계약

- `contracts/control-plane/memory.yaml` 의 `MemoryScope` 를 `MemoryScopeView` 로 바꾸고, `ProvenanceView.kind` 의 값을 독립 스키마 `ProvenanceKind` 로 뺀다.
- `contracts/changes/api-contracts-stage2-pr1.patch.md` 조각을 더한다.

### 3. 기억 영역 응답

- `MemoryDtos`, `TaskKnowledgeDtos` 의 응답 record 를 지우고 요청 record 만 남긴다. 응답을 채우는 정적 메서드는 `MemoryViews` 와 `TaskKnowledgeController` 에 둔다.
- 직접 쓴 `TaskKnowledgeCleanupReason` 을 지우고 생성 enum 을 쓴다.
- 기억 영역 계약의 `MemoryUseView` 는 대화 패키지(`ChatDtos`, `MemoryUseController`)에 있다. 중첩 record 를 지우고 컨트롤러가 생성 record 를 채운다.
- `CreateMemoryRequest.scope` 는 생성 enum `MemoryScopeView` 를 받고 컨트롤러가 도메인 값으로 바꾼다.

### 4. 테스트

- `GeneratedResponseTypesTest`: 기억 영역 컨트롤러의 응답 타입이 생성 패키지에 있는지 본다. 직접 쓴 타입을 돌려주면 실패한다.
- `MemoryResponseContractTest`: 계약에 없는 범위(SERVICE)로 만들기를 요청하면 4xx 이고 줄이 생기지 않는다.
- 응답 record 를 쓰던 기존 테스트의 import 와 enum 단언을 고친다.

### 5. 문서

- `contracts/README.md` 에 "Java 응답 record 생성" 절을, `design.md` 의 2단계 절에 구현과 달라진 점을 적는다.

## 검증

```bash
cd backend && ./gradlew archTest test --tests '*GeneratedResponseTypesTest' --tests '*MemoryResponseContractTest' --tests '*TaskKnowledgeEnumContractTest' --tests '*MemoryDocumentControllerTest' --tests '*MemoryControllerTest' --tests '*MemoryDocumentTest' --tests '*MemoryTopicListTest' --tests '*MemoryEncryptionTest' --tests '*McpKnowledgeToolTest' --tests '*MemoryUseControllerTest'
cd backend && ./gradlew checkstyleMain checkstyleTest spotlessCheck
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/gradle/libs.versions.toml` | 수정 |
| `backend/build.gradle.kts` | 수정 |
| `contracts/templates/java-record/model.mustache` | 신규 |
| `contracts/control-plane/memory.yaml` | 수정 |
| `contracts/changes/api-contracts-stage2-pr1.patch.md` | 신규 |
| `contracts/README.md` | 수정 |
| `docs/features/platform/api-contracts/design.md` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/memory/presentation/MemoryViews.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/memory/presentation/MemoryDtos.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/memory/presentation/MemoryController.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/memory/presentation/MemoryDocumentController.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/memory/taskknowledge/presentation/TaskKnowledgeDtos.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/memory/taskknowledge/presentation/TaskKnowledgeController.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/memory/taskknowledge/application/TaskKnowledgeCleanup.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/memory/taskknowledge/application/dto/PlaybookCleanupCandidate.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/memory/taskknowledge/application/dto/TaskKnowledgeCleanupReason.java` | 삭제 |
| `backend/core/src/main/java/com/bifos/assistant/chat/turn/presentation/ChatDtos.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/chat/turn/presentation/MemoryUseController.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/shared/contract/GeneratedResponseTypesTest.java` | 신규 |
| `backend/core/src/test/java/com/bifos/assistant/shared/contract/TaskKnowledgeEnumContractTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/memory/presentation/MemoryDocumentControllerTest.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/memory/MemoryResponseContractTest.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/memory/MemoryControllerTest.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/memory/MemoryDocumentTest.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/memory/MemoryTopicListTest.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/memory/MemoryEncryptionTest.java` | 수정 |
