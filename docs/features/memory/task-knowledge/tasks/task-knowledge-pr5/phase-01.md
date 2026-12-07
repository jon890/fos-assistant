# Phase 01. 개인 요령 수정과 정리 후보

**Execution profile**: standard

## 목표

비서가 읽은 개인 요령의 본문을 고치고, 사용자와 관리자가 각각 자기 범위의 정리 후보를 확인해 처리한다.

**범위 외**: 구매 기준선과 결제 내역의 운영 확인

## 컨텍스트

**요구사항**: REQ4, REQ6

**근거 문서**: `docs/features/memory/task-knowledge/spec.md`, `docs/features/memory/task-knowledge/design.md`

## 의도 메모

- 개인 요령 수정은 비서와 화면 모두 읽은 버전을 대조한다. 변경 전 원문은 기존 이력에 보관한다.
- 정리 후보는 조회할 때만 계산한다. 개인에서 겹친 후보를 다시 보지 않을 기간에는 별도의 확인 날짜를 쓴다.

## 작업 항목

### 1. OpenAPI 에 개인 요령의 조회 범위, 정리 후보와 처리 계약을 먼저 적는다.
### 2. MCP 에 읽은 항목 번호와 버전 검사를 추가하고 잠근 개인 요령을 수정한다. `McpKnowledgeToolTest.java` 에서 소유권, 이력, 대화의 변경 기록과 되돌리기를 확인한다.
### 3. 설정값과 기존 사용 기록으로 후보를 계산한다. 읽은 버전 확인 뒤 보관, 합치기, 그대로 두기를 처리한다.
### 4. 기억 화면에 개인 후보와 정리 동작을 붙인다. 공용 파일과 공용 후보는 관리자 화면에서 확인하고 원문 편집을 재사용한다.
### 5. 기능 문서와 상태, 품질 묶음을 갱신한다.

## 검증

```bash
cd backend && orch slot heavy -- ./gradlew :app:test --tests '*McpKnowledgeToolTest' --tests '*TaskKnowledge*Test' --tests '*ContractPathsTest'
orch slot heavy -- pnpm --dir web test:browser memory-capture.spec.ts admin-task-knowledge.spec.ts
orch slot heavy -- node scripts/dev/check-local.ts --fast
```

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ4 | 관리자, 일반 사용자, 공용 파일과 개인 요령 | 개인 목록과 이력 API, 관리자 파일 화면, 개인 제안을 확인 | 기억 화면은 내 요령만 보이고 공용 편집과 원문은 관리자에만 보임 | API 와 양 화면 폭의 브라우저 테스트 | worker | 없음 | PR 전 |
| REQ6 | 읽은 개인 요령과 그 버전 | 두 요청이 같은 버전으로 고치고 이력과 대화 기록, 다른 사용자의 수정 거부를 확인 | 하나만 성공하고 변경 전 이력과 대화의 변경 기록을 남김 | MCP 통합 테스트 | worker | 없음 | PR 전 |
| REQ6 | 낡거나 실패한 요령과 같은 사이트의 요령 | 목록, 그대로 두기, 보관, 합치기, 공용 파일 수정 확인 | 확인한 변경만 저장하고 공용 파일 수정은 새 버전을 남김 | API 와 양 화면 폭의 브라우저 테스트 | worker | 없음 | PR 전 |
| REQ6 | 배포된 작업 지식 묶음 | 평가 전용 사용자로 새 요령을 남기고 같은 요령을 고치는 문항 실행 | 고친 요령이 다시 읽히고 대화에 수정 기록이 남음 | 배포된 품질 평가 | 코디네이터 | 배포 | PR 뒤 |

## 변경 파일

| 파일 | 변경 |
| --- | --- |
| `contracts/control-plane/memory.yaml` | 수정 (개인 목록과 정리 동작 계약) |
| `contracts/control-plane/admin.yaml` | 수정 (공용 목록과 후보 처리 계약) |
| `backend/core/src/main/java/com/bifos/assistant/memory/taskknowledge/application/TaskKnowledge.java` | 수정 (버전을 확인하고 개인 요령 수정) |
| `backend/app/src/test/java/com/bifos/assistant/mcp/McpKnowledgeToolTest.java` | 수정 (MCP 수정 경로와 동시 수정 검증) |
| `web/test/browser/admin-task-knowledge.spec.ts` | 수정 (관리자 화면 검증) |
| `web/test/browser/memory-capture.spec.ts` | 수정 (기억 화면 검증) |
