# Phase 03. 문서와 동등성 테스트 정리

**Execution profile**: standard

## 목표

공통 지침 글의 원본이 "기본값" 이고 그룹이 고칠 수 있다는 것을 책임 문서에 적고, PR1 의 동등성 확인에만 쓴 테스트를 지운다.

**범위 외**: PR2 의 메뉴 문서(`admin-area/spec.md`, `platform/users/README.md`).

## 컨텍스트

**요구사항**: REQ2(동등성 확인 테스트를 지우고, 앞 phase 의 동작을 문서에 반영한다)

**근거 문서**: `docs/features/admin/shared-instructions/design.md` 의 "다른 기능의 규칙 변경", "검증 전략" 의 REQ2 줄

- `SharedInstructionsEquivalenceTest` 는 기본값을 고치는 다른 PR 마다 깨진다. 통과 결과를 PR 본문에 남기고 이 phase 에서 지운다.

## 의도 메모

- 각 절의 내용 규칙은 그 기능 문서가 그대로 갖는다(스펙 DECISION15). 문서마다 "기본값의 원본" 과 그룹이 고칠 수 있다는 한 줄만 더한다.

## 작업 항목

### 1. 스키마 문서

`backend/docs/data-schema.md`:
- `group_setting` 절에 `INSTRUCTION.<열쇠>` 의 JSON 모양, 칸의 뜻, 읽는 쪽(`SharedInstructions`), `MEDIUMTEXT` 로 넓힌 까닭, 읽지 못한 줄(실행은 그 절만 기본값, 관리자 API 는 오류), 기본값 상수를 지우거나 열쇠 이름을 바꾸는 PR 은 남은 줄을 옮기거나 지우는 마이그레이션을 함께 낸다는 규칙.
- "테이블을 추가하는 기준" 의 JSON 컬럼 예외 목록에 공통 지침의 절별 최근 20 버전 이력 한 줄.

### 2. 기능 문서

- `docs/features/chat/answer-quality/README.md` 의 "지침", `docs/features/memory/memory/README.md` 의 "공통 실행 지침", `docs/features/agent/service-concepts/README.md`, `docs/features/agent/tool-fallback/README.md`, `docs/features/chat/warm-companion/README.md`: 절 글의 원본이 기본값이고 그룹 관리자가 고칠 수 있다는 한 줄.
- `backend/docs/code-architecture.md` 의 `context` 줄: 그룹의 공통 지침 저장을 맡는다는 것.
- `test/e2e/fake-hermes/scenario-fixtures.ts` 의 머리 주석: 승인 카드 상수가 셋으로 나뉜 것.
- 이 기능의 `README.md`: 상태 줄을 "일부 구현" 으로 바꾸고 PR1 의 지금 동작(저장, 실행 반영, 관리자 API)을 적는다. "아직 구현하지 않았다" 가 PR1 배포 뒤 틀린 말이 되기 때문이다. `node scripts/docs/move-features.ts` 로 영역 목록 `docs/features/admin/README.md` 를 다시 만든다.
- `design.md`: 응답 칸에 버전의 `reason` 과 목록의 `lastReason` 을 더한다. "책임과 경계" 의 `context.application` 줄에 관리자 읽기와 쓰기를 `SharedInstructionEditor` 가 맡는다고 적는다. "다른 기능의 규칙 변경" 표의 README 줄을 PR1 이 지금 동작을, PR2 가 화면을 적는다로 고친다.

### 3. 기준 기본값 응답 칸 맞추기

`SharedInstructionEditor` 의 응답이 `baseDefault` 를 설계 "관리자 API" 대로 `DEFAULT_CHANGED` 일 때만 넣게 한다. 문서를 맞추다 찾은 어긋남이다.

### 4. 동등성 테스트 지우기

`backend/src/test/java/com/bifos/assistant/context/application/SharedInstructionsEquivalenceTest.java` 를 지운다.

## 검증

```bash
cd backend && HEAVY_SLOTS=2 orch slot heavy -- ./gradlew test --tests 'com.bifos.assistant.context.application.SharedInstructionsComposeTest' --tests 'com.bifos.assistant.admin.instruction.SharedInstructionAdminTest'
node --test test/repo/doc-files.test.ts test/e2e/unit/fake-hermes-controls.test.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/docs/data-schema.md` | 수정 |
| `backend/docs/code-architecture.md` | 수정 |
| `docs/features/chat/answer-quality/README.md` | 수정 |
| `docs/features/memory/memory/README.md` | 수정 |
| `docs/features/agent/service-concepts/README.md` | 수정 |
| `docs/features/agent/tool-fallback/README.md` | 수정 |
| `docs/features/chat/warm-companion/README.md` | 수정 |
| `docs/features/admin/shared-instructions/README.md` | 수정 |
| `docs/features/admin/shared-instructions/design.md` | 수정 |
| `docs/features/admin/README.md` | 수정 |
| `test/e2e/fake-hermes/scenario-fixtures.ts` | 수정 |
| `backend/src/main/java/com/bifos/assistant/context/application/SharedInstructionEditor.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/admin/instruction/SharedInstructionAdminTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/context/application/SharedInstructionsEquivalenceTest.java` | 삭제 |
