# Phase 01. 계약, 공통 항목의 형식과 조회, 편집과 정리 후보, 겹침 칸

**Execution profile**: standard

## 목표

예약 key `browser` 의 공통 항목을 공용 playbook 과 같은 길로 읽고 고치게 하고, 관리자 API 에 공통 표시와 겹침 까닭, 배포 이력 표시를 더한다.

**범위 외**: 배포 데이터 마이그레이션(phase 02), 도구와 지침(phase 03), 읽은 비율(phase 04).

## 컨텍스트

**요구사항**: REQ1, REQ5, REQ6

**근거 문서**: `docs/features/browser/browser-playbook/spec.md`, `docs/features/browser/browser-playbook/design.md` 의 "브라우저 공통 항목의 자리", "배포가 사이트 파일을 한 번 정리하기" 의 칸 표

- 형식 검사는 `backend/core/src/main/java/com/bifos/assistant/memory/taskknowledge/domain/PlaybookFormat.java` 의 `parse`, `readSections`, `siteKey` 다. 지금 `parse` 는 다섯 파일과 `domains` 를 모두 요구한다.
- 조회는 `ServicePlaybooks.sites`, `summaries`, `find`, 편집은 `ServicePlaybookEdits.edit`, `history`, `create` 다.
- 정리 후보는 `TaskKnowledgeCleanup.publicCandidates`, `keepPublic` 이다.
- 관리자 API 는 `backend/admin/src/main/java/com/bifos/assistant/admin/taskknowledge/presentation/TaskKnowledgeAdminController.java` 와 `TaskKnowledgeAdminDtos.java` 다.
- 계약은 `contracts/control-plane/admin.yaml`, `openapi.yaml`, `memory.yaml` 이고 코드보다 먼저 고친다.

## 의도 메모

- `PlaybookFormat.validSection` 에는 `all` 을 막지 않는다. 막힘 제안 기록이 `all` 절을 확인할 때 쓴다(설계).
- 겹침 칸은 엔티티에서 읽기만 하고 전용 `UPDATE` 로 비운다(`last_used_on` 과 같은 방식).

## 작업 항목

### 1. 계약

`admin.yaml` 과 `openapi.yaml` 의 공용 playbook 목록에 `common`, 정리 후보에 `COMMON_OVERLAP` 과 `overlapLines`, 이력 줄에 `deployed` 를 더한다. `memory.yaml` 의 정리 까닭 값에 `COMMON_OVERLAP` 을 더한다. `contracts/changes/` 에 변경 줄을 둔다.

### 2. 형식과 조회

`PlaybookFormat.COMMON = "browser"`, 공통 형식 파싱(`PLAYBOOK.md` 하나, 앞머리 `site`, `title`), 절 key `all` 거절, `siteKey("browser")`. `ServicePlaybooks.summaries` 에 `common` 과 맨 앞 정렬.

### 3. 편집, 이력, 정리 후보, 겹침 칸

SQL 마이그레이션 `V20261206142747__memory_task_common_overlap.sql` 로 `memory.task_common_overlap JSON NULL` 을 더하고 `Memory` 에 읽기 전용 필드를 둔다. `TaskKnowledgeRepository.clearCommonOverlap` 을 `edit` 와 `keepPublic` 이 부른다. 이력 줄은 수정자 번호가 비면 `deployed` 다. `create` 는 `browser` 를 거절한다.

### 4. 테스트

`PlaybookFormatTest` 에 공통 형식과 `all` 거절, `TaskKnowledgeAdminApiTest` 에 `common` 정렬, `COMMON_OVERLAP` 과 저장 뒤 사라짐, 그대로 두기 뒤 사라짐, `deployed` 이력, 공통 항목 저장과 되돌리기를 더한다.

## 검증

```bash
cd backend && orch slot heavy -- ./gradlew :core:test --tests '*PlaybookFormatTest' :app:test --tests '*TaskKnowledgeAdminApiTest' --tests '*ContractPathsTest'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `contracts/control-plane/admin.yaml` | 수정 |
| `contracts/control-plane/openapi.yaml` | 수정 |
| `contracts/control-plane/memory.yaml` | 수정 |
| `backend/core/src/main/resources/db/migration/V20261206142747__memory_task_common_overlap.sql` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/memory/taskknowledge/domain/PlaybookFormat.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/memory/taskknowledge/application/ServicePlaybooks.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/memory/taskknowledge/application/ServicePlaybookEdits.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/memory/taskknowledge/application/TaskKnowledgeCleanup.java` | 수정 |
| `backend/admin/src/main/java/com/bifos/assistant/admin/taskknowledge/presentation/TaskKnowledgeAdminDtos.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/memory/taskknowledge/application/PlaybookFormatTest.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/admin/taskknowledge/TaskKnowledgeAdminApiTest.java` | 수정 |
