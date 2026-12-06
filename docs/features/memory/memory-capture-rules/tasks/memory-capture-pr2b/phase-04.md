# Phase 04. 하루 정리 실행기와 코드 단계

**Execution profile**: standard

## 목표

`MemoryOrganizeRunner` 가 한 시간마다 사용자의 개인 맥락 collection 마다 정리가 필요한지 보고, 코드 단계(비밀값 치우기, 거절 줄과 옛 대체 줄 지우기) 뒤 모델 실행을 열고, 성공하면 남은 제안을 지우고 그날 알림 줄 하나를 남긴다.

**범위 외**: fos-ctx 변경(phase 05). 자동 보관(PR3).

## 컨텍스트

**요구사항**: REQ8

**근거 문서**: `docs/features/memory/memory-capture-rules/design.md` 의 "하루 정리(PR2)", "하루 정리 실행", "실패와 일관성" 의 배포 순서

- 처음 채우기 실행기 `proactive/seed/application/KnowledgeSeedRunner.java` 가 같은 모양(기본 비서, 판정 plugin 확인, 바쁜 사용자 건너뛰기, `ProactiveCheckService` 로 열기)이다
- 점검 자리(`CHECK_RUN` 대화)는 살펴보기마다 새로 만들고 끝나면 `CheckRunSpots` 가 닫고 `ConversationPurger` 가 그 Hermes session 을 지운다. 그래서 실행마다 새 session 이고 끝나면 지워진다
- 살펴보기가 끝나면 `ProactiveCheckEnded(rootId)` 사건이 나간다

## 의도 메모

- 배포 순서: fos-ctx 가 배포되기 전에는 열지 않도록 설정 스위치 `assistant.memory-organize.enabled`(기본 거짓)를 둔다. 운영자가 fos-ctx 배포 뒤 켠다
- 끝난 뒤 처리(남은 제안 지우기, 알림 판정)는 사건이 아니라 매 차례 `runOnce` 가 한다. 루트가 아직 돌면 기다린다(`KnowledgeSeedRunner.rootRunning` 과 같다). 상한, 바쁨, 판정 plugin 없음으로 열지 않고 끝나는 날도 알림을 놓치지 않는다
- 남은 제안 지우기는 그날 성공한 줄의 collection 마다 다시 돌려도 결과가 같다. 알림은 그날 같은 끝맺음 링크의 알림 줄이 기본 대화에 이미 있으면 남기지 않는다(`RoomNotices` 에 확인을 더한다)
- 판정 plugin 이 없거나 바쁜 사용자는 열지 않고 다음 후보로 넘어간다. 코드 단계는 실행을 열 collection 에만 돌린다

## 작업 항목

### 1. 코드 단계 `memory/organize/application/MemoryOrganizeCleanup.java`

`memory/application` 의 클래스 수가 상한(30)에 닿아 하루 정리의 memory 쪽 클래스는 하위 기능 패키지 `memory.organize` 에 둔다.

- `clean(userId, collection)`: 그 사용자의 그 collection 의 `USER` 범위 줄(쓰는 중, 보관, 제안)에서 `MemorySecrets` 가 찾은 자리를 `[지움]` 으로 바꾼다. 남는 글이 비밀값 이름, 구분 표지, 공백, 문장 부호뿐이면 줄을 지운다. 바꾸거나 지운 줄의 모든 버전 값을 지우고(`erased_at`) 바꾼 줄에 `CLEANUP` 표시를 더한다. 버전 까닭은 `organize:secret`
- 거절 줄(`REJECTED`)과 옛 대체 줄(`superseded_by_memory_id` 가 찬 줄)을 값 없이 지운다(`organize:rejected`, `organize:superseded`)
- `MemorySecrets` 에 찾은 자리를 바꾸는 `redact` 와 남는 글 판정을 더한다
- 다시 돌아도 결과가 같다

### 2. 정리 입력 `memory/organize/application/MemoryOrganizeInputs.java`

- `collectionsOf(userId)`: 그 사용자의 `USER` 범위 줄이 있는 collection 가운데 `task-knowledge` 가 아닌 것
- `needed(userId, collection, lastSuccessAt)`: 남은 제안이 있거나, 그 뒤 바뀐 주제 문서가 있거나, 한 번도 정리하지 않았다
- `proposalsOf(userId, collection)`: 남은 제안(번호, 종류, 대상 번호, 제목, 본문)
- `deleteProposals(userId, collection)`, `changesOn(userId, day, executionIds)`(알림 판정용 수와 보관만인지)

### 3. 실행기 `proactive/organize/application/MemoryOrganizeRunner.java`

- `@Scheduled` 한 시간마다 `runOnce()`. 스위치가 꺼져 있으면 아무것도 하지 않는다. 배포 중(`DeployIntake.admitAuto`)이면 미룬다
- 도는 `MEMORY_ORGANIZE` 줄이 있으면 열지 않는다(한 번에 하나)
- 사용자와 collection 을 차례로 보고, 그날 성공 줄이 없고 실패 줄이 3 미만이며 정리가 필요하고(마지막 성공 날에 상한을 다 쓴 경우 포함) 그 사용자의 그날 상한이 남은 첫 collection 하나를 고른다. 코드 단계를 돌리고 `ProactiveCheckService.startMemoryOrganize` 로 연다
- 지시 `ProactiveCheckInstructions.MEMORY_ORGANIZE_RULES` 와 입력(오늘 날짜, collection, 남은 제안 목록을 `<external-data>` 로 감쌈)을 `ProactiveCheckRun` 에 더한다
- 매 차례 끝난 뒤 처리: 그날 성공한 하루 정리 줄의 collection 마다 남은 제안을 지운다. 그날 하루 정리 줄이 있는 사용자 가운데 더 열 collection 이 없는 사용자에게 알림을 판정해 기본 대화에 한 줄을 남긴다(`RoomNotices`)
- 지시 `MEMORY_ORGANIZE_RULES` 는 같은 주제 합치기(`replaces`), 남기지 않을 것의 보관(`knowledge_archive`), 남은 제안의 옮기기(새 문서, 고치기는 `memory_id` 와 제안 번호를 `replaces` 에 함께, 보관)와 버리기, 새 기억을 만들지 않음, 바깥 도구가 없음을 적는다. `memory_remember` 의 `replaces` 와 `memory_id` 를 함께 주는 것은 이 트리에서만 받는다

### 4. 이 phase 를 검증하는 `backend/app/src/test/java/com/bifos/assistant/proactive/MemoryOrganizeRunnerTest.java`

- 코드 단계: 비밀값 바꾸기, 비밀값만 있던 줄 지우기, 짧은 사실 남기기, 버전 값 지우기, 거절 줄과 옛 대체 줄 지우기, 두 번 돌려도 같음
- 실행 자리: 정리 실행이 새 점검 자리에서 열리고, 끝나면 그 자리가 닫혀 가짜 Hermes 에 그 session 의 지우기 호출이 간다
- 실행기: 스위치 꺼짐이면 열지 않음, collection 마다 하루 한 번, 실패는 세 번까지, 상한을 다 쓴 날의 collection 이 다음 날 다시 골라짐, 성공했을 때만 제안 지우기, 알림 줄 하나, 바뀐 것이 없으면 알림 없음

## 검증

```bash
cd backend && orch slot heavy -- ./gradlew :app:test --tests '*MemoryOrganizeRunnerTest' --tests '*KnowledgeSeedRunnerTest' --tests '*MemoryOrganizeGuardTest'
cd backend && orch slot heavy -- ./gradlew checkstyleMain checkstyleTest archTest
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/core/src/main/java/com/bifos/assistant/memory/organize/application/MemoryOrganizeCleanup.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/memory/organize/application/MemoryOrganizeInputs.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/memory/domain/MemorySecrets.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/memory/infra/MemoryRepository.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/proactive/organize/application/MemoryOrganizeRunner.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/proactive/organize/config/MemoryOrganizeProperties.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/proactive/check/application/ProactiveCheckInstructions.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/proactive/check/application/ProactiveCheckRun.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/proactive/check/infra/ProactiveCheckRepository.java` | 수정 |
| `backend/core/src/main/resources/application.yml` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/proactive/MemoryOrganizeRunnerTest.java` | 신규 |
