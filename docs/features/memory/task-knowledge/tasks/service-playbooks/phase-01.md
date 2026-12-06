# Phase 01. 공용 파일의 DB 전환과 API

**Execution profile**: standard

## 목표

공용 파일의 DB 전환과 API를 완료한다.

**범위 외**: 공용 제안, 정리 후보와 운영 배포.

## 컨텍스트

**요구사항**: REQ1, REQ3, REQ4, REQ6, REQ9, REQ13

**근거 문서**: `docs/features/memory/task-knowledge/spec.md`, `docs/features/memory/task-knowledge/design.md`

## 의도 메모

- 사용 기록과 편집 이력의 갱신 경로를 분리한다.

## 작업 항목

### 1. 예약된 SQL에 `SERVICE` 문서 key의 생성 열과 유일 색인을 둔다. 뒤 Java 마이그레이션은 전환 시점 원문을 고정해 읽고, 기존 키를 보존하며 빠진 파일만 채운다.
### 2. 기존 파서를 재사용한다. DB에서 사이트 파일과 버전을 함께 조회하고, 공통 지침과 사이트 판정 및 MCP 읽기를 같은 DB 조회에 연결한다.
### 3. 같은 트리가 읽은 현재 파일 버전에만 사용과 실패를 한 번 기록한다. 일반 기억 조회와 기동 이관은 공용 행을 건너뛴다.
### 4. `ServicePlaybookSeedTest.java` 와 MCP 회귀 테스트를 실행한다.

원문 보존, 개인 우선, 공용 결과 참조를 확인한다.

### 5. OpenAPI에 공용 조회, 관리자 상대 경로별 파일 및 버전 이력, 원문 저장과 되돌리기, 충돌 응답을 적는다.
### 6. core에서 사이트 잠금과 검증, 기억 이력을 한 트랜잭션으로 처리한다. admin 모듈은 권한과 HTTP를 맡는다. 일반 사용자의 공용 읽기는 개인 수정과 삭제 API와 분리한다.
### 7. 실행 참조의 구형 배포 해시와 신규 파일 버전을 해석한다. 평가 묶음의 절 비교를 전환하고 품질 집계에 편집과 되돌리기 날짜를 더한다.
### 8. 다른 그룹의 관리자, 일반 사용자, KEK를 켠 설치와 동시에 낸 요청을 테스트한다.

## 검증

```bash
cd backend && orch slot heavy -- ./gradlew :app:test --tests '*McpMemoryToolTest' --tests '*McpKnowledgeToolTest'
cd backend && orch slot heavy -- ./gradlew :core:test --tests '*ServicePlaybookSeedTest'
cd backend && orch slot heavy -- ./gradlew :app:test --tests '*TaskKnowledge*' --tests '*TaskOutcome*' --tests '*ContractPathsTest'
cd backend && orch slot heavy -- ./gradlew :core:test --tests '*EvalJudgeTest' --tests '*EvalBundlesTest'
pnpm --dir web contracts:lint
```

## 변경 파일

| 파일 | 변경 |
| --- | --- |
| `backend/core/src/main/resources/db/migration/V20261204150032__service_playbook_key.sql` | 신규 |
| `backend/core/src/main/java/db/migration/V20261204150033__SeedServicePlaybooks.java` | 신규 |
| `backend/core/src/main/resources/playbooks/*-seed-20261204150033/**/*.md` | 신규/수정 |
| `backend/core/src/main/resources/playbooks/**/*.md` | 삭제 |
| `backend/core/src/main/java/com/bifos/assistant/memory/**` | 신규/수정 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/taskknowledge/**` | 신규/수정 |
| `backend/core/src/main/java/com/bifos/assistant/context/application/SharedInstructions.java` | 수정 |
| `backend/app/src/test/**` | 신규/수정 |
| `backend/core/src/test/java/com/bifos/assistant/memory/taskknowledge/application/ServicePlaybookSeedTest.java` | 신규 |
| `backend/core/src/testFixtures/**` | 신규/수정 |
| `contracts/**` | 신규/수정 |
| `backend/core/src/main/java/com/bifos/assistant/quality/**` | 신규/수정 |
| `backend/core/src/main/resources/quality/bundles/task-knowledge.json` | 수정 |
| `backend/admin/src/main/java/com/bifos/assistant/admin/**` | 신규/수정 |
| `backend/docs/**` | 신규/수정 |
| `docs/code-rules/rule-65.md` | 수정 |
| `docs/features/memory/task-knowledge/README.md` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/memory/taskknowledge/application/RepoPlaybooksTest.java` | 삭제 |
| `backend/core/src/test/java/com/bifos/assistant/memory/taskknowledge/application/PlaybookFormatTest.java` | 신규 |
| `backend/core/src/test/java/com/bifos/assistant/context/application/SharedInstructionsComposeTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/quality/application/EvalJudgeTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/quality/application/EvalBundlesTest.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/context/application/TaskKnowledgeInstructions.java` | 수정 |
| `docs/features/memory/task-knowledge/design.md` | 수정 |
| `docs/features/admin/agent-quality/design.md` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/memory/taskknowledge/application/RepoPlaybooks.java` | 삭제 |
| `backend/core/src/main/java/com/bifos/assistant/memory/taskknowledge/application/dto/RepoPlaybook.java` | 삭제 |
