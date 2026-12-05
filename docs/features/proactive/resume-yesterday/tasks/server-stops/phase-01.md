# Phase 01. 브리핑 줄에 짚은 일을 적는 칸을 더한다

**Execution profile**: standard

## 목표

`proactive_check.resume_items`(JSON, NULL 허용)를 더하고, 엔티티 저장이 덮지 않게 전용 `UPDATE` 로만 적고 기간으로 읽는 저장소 메서드를 만든다.

**범위 외**: 언제 적는지(phase 02), 모을 때 빼는 일(phase 04).

## 컨텍스트

**요구사항**: REQ3

**근거 문서**: `docs/features/proactive/resume-yesterday/design.md` 의 "짚은 일 기록", 설계 DECISION1

- 마이그레이션 번호는 `orch queue reserve` 로 받은 `V20261204150013` 이다
- record JSON 칸 매핑은 같은 엔티티의 `report` 칸 선례(`CheckReportJsonConverter`, tools.jackson `JsonMapper`, `@Convert`)를 따른다. `Instant` 를 담은 record 라 Hibernate 의 JSON 변환에 기대지 않는다
- 전용 갱신은 `ConnectorHandoffRepository.close` 의 `@Modifying(flushAutomatically = true, clearAutomatically = true)` 꼴을 따른다(rule-68)

## 의도 메모

- 출처마다 표시 칸을 두는 안과 판단 피드백 사건 표를 쓰는 안은 기각했다(설계 DECISION1)
- 엔티티 필드는 `insertable = false, updatable = false` 라 `ProactiveCheckRun.record` 의 `save` 가 PR2 의 `resumedAt` 표시를 덮지 않는다

## 작업 항목

### 1. `backend/src/main/resources/db/migration/V20261204150013__proactive_check_resume_items.sql` 신규

`ALTER TABLE proactive_check ADD COLUMN resume_items JSON NULL;` DDL 만 둔다.

### 2. `backend/src/main/java/com/bifos/assistant/proactive/check/domain/ResumeItems.java` 와 `ResumeItemsJsonConverter.java` 신규

`record ResumeItems(int version, List<Item> items)` 와 `record Item(String id, List<String> stops, String lead, Long conversationId, String work, Instant stoppedAt, Instant resumedAt, List<String> released)`. 버전 상수 1, 사용자 글은 담지 않는다. `keys()` 는 모든 항목의 `stops` 를 모은 집합이다. 열쇠 꼴은 설계 "멈춤 모으기" 표의 `action:<공개 번호>`, `ask:<메시지 번호>`, `question:<물은 실행 번호>` 이고 PR2 가 같은 꼴로 읽는다. 변환기는 `CheckReportJsonConverter` 와 같은 꼴이다.

### 3. `backend/src/main/java/com/bifos/assistant/proactive/check/domain/ProactiveCheck.java` 수정

`resume_items` 를 `@Convert(converter = ResumeItemsJsonConverter.class) @Column(name = "resume_items", columnDefinition = "JSON", insertable = false, updatable = false) private ResumeItems resumeItems;` 로 읽기만 한다.

### 4. `backend/src/main/java/com/bifos/assistant/proactive/check/infra/ProactiveCheckRepository.java` 수정

- `recordResumeItems(Long id, ResumeItems items)`: `update ProactiveCheck c set c.resumeItems = :items where c.id = :id`
- `findResumeItemsSince(Long userId, Instant after)`: 그 사용자의 `BRIEFING` 줄 가운데 `startedAt > after` 이고 칸이 찬 것의 `resumeItems`

### 5. `backend/docs/data-schema.md` 수정

`proactive_check` 절에 `resume_items` 한 줄(브리핑 줄에만, 답을 남긴 브리핑만, 번호와 열쇠와 시각만, 전용 갱신만)과 "테이블을 추가하는 기준" 의 JSON 칸 예외 목록에 이 칸을 더한다.

### 6. 이 phase 를 검증하는 `backend/src/test/java/com/bifos/assistant/proactive/ProactiveCheckRepositoryTest.java` 수정

브리핑 줄을 저장하고 `recordResumeItems` 로 적은 뒤 `findResumeItemsSince` 가 그 항목을 돌려주고, 같은 엔티티를 다시 `save` 해도 칸이 남는지 본다. 기간 앞 줄과 다른 계기의 줄은 돌려주지 않는다.

## 검증

```bash
cd backend && ./gradlew test --tests 'com.bifos.assistant.proactive.ProactiveCheckRepositoryTest' --tests '*JpaAuditingMigrationTest'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/resources/db/migration/V20261204150013__proactive_check_resume_items.sql` | 신규 |
| `backend/src/main/java/com/bifos/assistant/proactive/check/domain/ResumeItems.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/proactive/check/domain/ResumeItemsJsonConverter.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/proactive/check/domain/ProactiveCheck.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/proactive/check/infra/ProactiveCheckRepository.java` | 수정 |
| `backend/docs/data-schema.md` | 수정 |
| `backend/src/test/java/com/bifos/assistant/proactive/ProactiveCheckRepositoryTest.java` | 수정 |
