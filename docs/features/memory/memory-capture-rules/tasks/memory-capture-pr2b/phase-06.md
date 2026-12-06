# Phase 06. 검토할 기억과 받아들이기, 거절 API 를 지우고 문서를 맞춘다

**Execution profile**: standard

## 목표

`POST /api/v1/memories/{id}/accept`, `reject` 와 화면의 검토할 기억 절, 제안 수 표시, 대화의 받아들이기 단추를 지우고, 이 PR 의 동작을 책임 문서에 옮긴 뒤 계획 폴더를 지운다.

**범위 외**: `/memory` 한 목록 화면(PR2c).

## 컨텍스트

**요구사항**: REQ2

**근거 문서**: `docs/features/memory/memory-capture-rules/design.md` 의 "주제 문서 한 꼴(PR2)" 의 화면 절, "남아 있는 제안과 거절 줄", "다른 기능의 규칙 변경"

- 컨트롤러 `MemoryController.accept`, `reject`, 계약 `contracts/control-plane/memory.yaml`, `openapi.yaml`
- 웹: `web/src/app/api/memories/[id]/accept`, `reject` route, `web/src/lib/memory-capture-api.ts` 의 `decideMemory`, `web/src/components/memory/memory-review-section.tsx`, `memory-proposal.tsx`, `memory-list.tsx`, `web/src/components/chat/memory-capture-list.tsx`, `web/src/components/shell/settings-shell.tsx`

## 의도 메모

- 화면은 API 호출을 떼는 작은 연결만 한다. 한 목록 화면은 PR2c 다
- 남은 제안은 하루 정리가 처리하므로 화면에서 보이지 않아도 실행에 들지 않는다

## 작업 항목

### 1. backend

- `MemoryController` 의 두 경로와 `MemoryService.reject` 를 지운다. 계약 두 파일에서 경로를 지운다
- `MemoryService.accept` 는 같은 글의 제안을 받아들이는 바로 저장이 쓰므로 남긴다

### 2. web

- 나를 기다리는 카드의 남은 제안 후보(`attention/application/MemoryProposalCandidates.java`)와 웹 `web/src/lib/attention.ts` 의 `MEMORY_PROPOSED` 처리를 지운다
- 두 route 와 `decideMemory`, 검토할 기억 절, 제안 카드, 제안 수 사건과 표시, 대화 기록의 제안 줄 단추를 지운다
- `web/test/browser/memory.spec.ts` 의 제안 사례를 지우거나 새 동작(절 없음)으로 바꾼다

### 3. 문서

- `docs/features/memory/memory/README.md` 의 "합치기", "기억의 대체", "기억 화면", 하루 정리 절
- `backend/docs/data-schema.md` 의 `proactive_check.target_collection`, `MEMORY_ORGANIZE`, `organize:*`, `merged:*`
- `docs/features/memory/memory-capture-rules/README.md` 의 PR2b 상태와 지금 동작, `node scripts/docs/move-features.ts`
- 개인 지식 그래프 README 의 고치기 제안 대체 줄, fos-ctx README(phase 05)
- 이 계획 폴더 `docs/features/memory/memory-capture-rules/tasks/memory-capture-pr2b/` 를 지운다

### 4. 이 phase 를 검증하는 테스트

- `backend/app/src/test/java/com/bifos/assistant/memory/MemoryControllerTest.java`: 받아들이기와 거절 경로가 없음
- `web/test/browser/memory.spec.ts`: 검토할 기억 절과 제안 수 표시가 없음

## 검증

```bash
cd backend && orch slot heavy -- ./gradlew :app:test --tests '*MemoryControllerTest' --tests '*ContractPathsTest' --tests '*MemoryServiceTest'
cd web && pnpm lint && pnpm typecheck
orch slot heavy -- pnpm --dir web test:browser memory.spec.ts
orch slot heavy -- node scripts/dev/check-local.ts --fast
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/core/src/main/java/com/bifos/assistant/memory/presentation/MemoryController.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/attention/application/MemoryProposalCandidates.java` | 수정 |
| `web/src/lib/attention.ts` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/memory/application/MemoryService.java` | 수정 |
| `contracts/control-plane/memory.yaml` | 수정 |
| `contracts/control-plane/openapi.yaml` | 수정 |
| `web/src/app/api/memories/[id]/accept/route.ts` | 삭제 |
| `web/src/app/api/memories/[id]/reject/route.ts` | 삭제 |
| `web/src/lib/memory-capture-api.ts` | 수정 |
| `web/src/components/memory/memory-review-section.tsx` | 삭제 |
| `web/src/components/memory/memory-proposal.tsx` | 삭제 |
| `web/src/components/memory/memory-list.tsx` | 수정 |
| `web/src/components/chat/memory-capture-list.tsx` | 수정 |
| `web/src/components/shell/settings-shell.tsx` | 수정 |
| `web/test/browser/memory.spec.ts` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/memory/MemoryControllerTest.java` | 수정 |
| `docs/features/memory/memory/README.md` | 수정 |
| `docs/features/memory/memory-capture-rules/README.md` | 수정 |
| `backend/docs/data-schema.md` | 수정 |
