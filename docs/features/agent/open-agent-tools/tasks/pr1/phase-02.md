# Phase 02. 기존 에이전트에 새로 내려온 도구를 한 번 켠다

**Execution profile**: standard

## 목표

배포 때 기존 `PRIVATE` 에이전트의 다시 시도 칸에 새로 내려온 다섯 도구를 더해, 5분 주기 작업이 켜게 한다(REQ8).

**범위 외**: 그룹 공개 에이전트의 채우기는 PR2 다.

## 컨텍스트

**요구사항**: REQ8

**근거 문서**: `docs/features/agent/open-agent-tools/spec.md`, `docs/features/agent/open-agent-tools/design.md` 의 "PR1 주인 등급과 기본 켜기" 의 데이터 마이그레이션 줄

- 선례: `backend/src/main/resources/db/migration/V20261105074418__agent_pending_default_toolsets_backfill.sql` 과 `AgentPendingToolsetsTest.backfillMarksOnlyPrimaryAgents`.
- 다시 시도 작업은 `AgentPendingToolsets.attemptLocked` 이고, 비밀값 요청 스킬이 있으면 `AgentDefaultToolsets.enablePending` 이 `SKILL_REQUESTS_SECRETS` 를 낸다.

## 의도 메모

- 기존 값과 합친다. 한 문장의 `UPDATE` 로 `CONCAT_WS` 와 `LIKE` 를 쓴다. H2 와 MySQL 이 모두 받는다.
- 비밀값 요청 스킬이 있으면 셸 계열 이름만 칸에서 비우고 알리지 않는다. 그림과 영상은 스킬과 상관없이 켠다. 그래서 `enablePending` 의 스킬 검사는 셸 계열 이름이 있을 때만 한다.
- 옛 커넥터 에이전트는 남아 있지 않다(ADR-083 의 2026-10-15 줄, `agent.connector_managed` 삭제). 그래서 따로 제외하지 않는다.
- 옛 `SKILL` 알림을 읽음으로 바꾸는 길을 남기려고 알림 까닭 이름은 지우지 않는다.

## 작업 항목

### 1. 마이그레이션 `V20261201234826__agent_pending_open_toolsets_backfill.sql`

`deleted_at IS NULL`, `visibility = 'PRIVATE'`, `owner_user_id IS NOT NULL` 인 줄의 `pending_default_toolsets` 에 `terminal`, `file`, `code_execution`, `image_gen`, `video_gen` 가운데 없는 이름을 더한다.

### 2. `AgentPendingToolsets` 와 `AgentDefaultToolsets.enablePending`

- 셸 계열 이름이 있고 비밀값 요청 스킬이 있을 때만 `SKILL_REQUESTS_SECRETS`. 그 결과는 셸 계열 이름을 칸에서 빼고 남은 이름을 다음 차례에 켠다.
- 알림 본문의 "기본 비서" 를 에이전트 이름으로, 도구 이름을 사람 말로 바꾼다.

### 3. 테스트 `AgentPendingToolsetsTest`

- 마이그레이션이 비공개 에이전트에만 다섯 도구를 기존 값과 합쳐 넣고, 그룹 공개와 지운 에이전트는 건드리지 않는다.
- 비밀값 요청 스킬이 있으면 셸 계열만 빠지고 그림 만들기는 켜진다.

## 검증

```bash
cd backend && orch slot heavy -- ./gradlew test --tests 'com.bifos.assistant.agent.AgentPendingToolsetsTest' --tests 'com.bifos.assistant.agent.AgentPendingSkipShellTest'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/resources/db/migration/V20261201234826__agent_pending_open_toolsets_backfill.sql` | 신규 |
| `backend/src/main/java/com/bifos/assistant/agent/application/AgentPendingToolsets.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/agent/application/AgentDefaultToolsets.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/agent/application/dto/PendingToolsetOutcome.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/agent/AgentPendingToolsetsTest.java` | 수정 |
