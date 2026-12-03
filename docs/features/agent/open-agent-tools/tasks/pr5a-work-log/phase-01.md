# Phase 01. work_log 테이블과 worklog 패키지

**Execution profile**: standard

## 목표

작업 기록 한 줄을 실행 전에 커밋하고, 결과를 한 번 채우고, 원문을 지우고, 사용자 줄을 지우는 길만 가진 `worklog` 패키지를 만든다.

**범위 외**: 기록을 부르는 자리(phase 02, 03), 조회 API 와 화면(PR5c), 셸과 비밀값(PR5b).

## 컨텍스트

**요구사항**: REQ12, REQ13

**근거 문서**: `docs/features/agent/open-agent-tools/design.md` 의 "PR5 작업 기록", `docs/adr/ADR-20261203-work-log.md`

- 봉인은 `crypto.domain.OwnedTextCipher` 의 `seal(KeyOwner.user(userId), aad, plain)` 을 쓴다. 꺼져 있거나 `IllegalStateException` 이면 기록 실패다(`chat/contentdraft/infra/ContentDraftBodies.java` 와 같은 판정).
- 층 순서는 `backend/src/test/java/com/bifos/assistant/architecture/TopLevelPackageOrder.java` 의 `ORDER` 에서 `user` 와 `browser` 사이다.
- 마이그레이션 번호는 예약한 `V20261201234827__work_log.sql` 이다.

## 의도 메모

- 결과 채우기는 `UPDATE ... WHERE result IS NULL` 조건부 갱신이다. hook 과 실행 마무리가 함께 와도 먼저 온 쪽만 남는다(rule-68).
- `record` 는 `REQUIRES_NEW` 가 아니라 부르는 쪽 트랜잭션에 참여한다(`REQUIRED`). 플러그인 판정과 승인은 같은 트랜잭션에서 줄을 함께 커밋해야 한다. 트랜잭션이 없는 화면 조작은 자기 트랜잭션에서 커밋된다.
- 원문은 64 KiB(UTF-8)를 넘으면 앞 64 KiB 와 전체 바이트 수, SHA-256 을 JSON 으로 남긴다.

## 작업 항목

### 1. 마이그레이션과 엔티티

`work_log` 테이블(칸은 설계 표), `UNIQUE(user_id, source_key)`, `(user_id, occurred_at)` 와 `(execution_id)`, `(conversation_public_id)` 색인, `user_id` 외래 키. 엔티티 `WorkLog`, 종류 `WorkLogKind`, 결과 `WorkLogResult`.

### 2. 저장소와 쓰기

`WorkLogRepository`(넣기, 결과 채우기, 실행의 빈 결과 채우기, 대화 원문 지우기, 사용자 줄 지우기). `WorkLogWriter.record(WorkLogEntry)` 는 같은 키가 있으면 그 줄을 돌려주고 없으면 봉인해 넣는다. `WorkLogResults` 는 결과 채우기와 정리를 연다.

### 3. 검사

ArchUnit: `WorkLogRepository` 는 `worklog` 밖에서 쓰지 않는다. 저장소의 `@Modifying` 질의는 정한 넷뿐이다. 정리 분류(`purge/tables.tsv`, `purge/fixture.sql`), `backend/docs/data-schema.md` 의 `work_log` 절.

## 검증

```bash
cd backend && ./gradlew test --tests '*WorkLog*' --tests '*ArchitectureRulesTest' --tests '*TopLevelPackageOrderTest' --tests '*PurgeClassificationTest'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/resources/db/migration/V20261201234827__work_log.sql` | 신규 |
| `backend/src/main/java/com/bifos/assistant/worklog/domain/WorkLog.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/worklog/domain/type/WorkLogKind.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/worklog/domain/type/WorkLogResult.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/worklog/infra/WorkLogRepository.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/worklog/application/WorkLogWriter.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/worklog/application/WorkLogResults.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/worklog/application/dto/WorkLogEntry.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/worklog/application/WorkLogWriterTest.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/architecture/TopLevelPackageOrder.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/architecture/WorkLogPlacementTest.java` | 신규 |
| `backend/src/test/resources/purge/tables.tsv` | 수정 |
| `backend/src/test/resources/purge/fixture.sql` | 수정 |
| `backend/docs/data-schema.md` | 수정 |
