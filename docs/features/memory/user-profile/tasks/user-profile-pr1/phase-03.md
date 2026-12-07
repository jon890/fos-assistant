# Phase 03. 실행 지시문의 프로필 구역

**Execution profile**: standard

## 목표

켜진 사용자의 모든 실행 지시문에 공통 지침 바로 뒤 프로필 구역을 넣는다.

**범위 외**: 기억 가림(PR2).

## 컨텍스트

**요구사항**: REQ4, REQ5, REQ6, REQ10, REQ11

**근거 문서**: `docs/features/memory/user-profile/design.md` 의 "실행 지시문의 프로필 구역"

- 넣는 자리는 `ContextAssembler.withResponseInstructions` 이고 `AssembledContext.withInstructions` 로 `turnMemory` 를 지킨다
- 구역은 `context.application.UserProfileInstructions` 가 만들고 `memory.userprofile.application` 의 읽기만 부른다

## 의도 메모

- `ContextAssembler` 는 파일 길이 상한(500줄)에 가까워 구역 글은 모두 `UserProfileInstructions` 에 두고 조립에는 호출 한 줄만 더한다

## 작업 항목

### 1. `UserProfileInstructions` 와 조립 순서

### 2. 테스트

`UserProfileInstructionsTest`(값과 빈 칸, 기념일 이름만, 가장 긴 구역 1,000자 안, 범위마다 안내 줄, 물어볼 빈 칸). 조립기를 지나는 켜진 사용자와 꺼진 사용자 사례는 phase 5 의 `UserProfileApiTest` 가 본다.

### 3. 문서

`backend/docs/code-architecture.md` 의 "instructions 를 조립하는 순서".

## 검증

```bash
cd backend && ./gradlew :app:test --tests '*UserProfileInstructions*' --tests '*ContextAssemblerHybrid*'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/core/src/main/java/com/bifos/assistant/context/application/UserProfileInstructions.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/context/application/ContextAssembler.java` | 수정 |
| `backend/core/src/testFixtures/java/com/bifos/assistant/testsupport/TestContextAssemblers.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/context/ContextAssemblerHybridTest.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/context/eval/MemoryEmbeddingEvalTest.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/context/UserProfileInstructionsTest.java` | 신규 |
| `backend/docs/code-architecture.md` | 수정 |
