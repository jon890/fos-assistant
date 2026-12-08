# Phase 01. 기억의 가림 칸 저장

**Execution profile**: standard

## 목표

기억 줄에 프로필 칸별 조각을 적는 칸 `memory.profile_hold` 와 그 값의 모양, 암호화, 읽고 쓰는 길을 만든다. 뒤 phase 의 가린 글 읽기와 처음 나누기가 이 칸을 쓴다.

**범위 외**: 가림을 실행용 읽기에 적용하는 일(phase 02), 처음 나누기(phase 04), 확인 흐름(phase 05).

## 컨텍스트

**요구사항**: REQ7

**근거 문서**: `docs/features/memory/user-profile/design.md` 의 "저장(PR1)" 표의 `memory.profile_hold` 줄, "처음 나누기(PR2)" 3, 4단계, "가린 글로 읽기(PR2)", "실패와 일관성" 의 암호화, `backend/docs/data-schema.md` 의 "마이그레이션 작성 규칙" 과 본문 암호화 표.

- 마이그레이션 번호는 예약했다: `backend/core/src/main/resources/db/migration/V20261206142800__memory_profile_hold.sql`. DDL 만 둔다(PR1 의 `V20261206142754__user_profile_fields.sql` 과 같은 모양, 한국어 COMMENT).
- 기억 본문 암호화는 `memory.domain.SealedMemoryText`, `MemoryTextOpener`, `memory.infra.MemoryTextLoadListener` 와 `memory.application.MemoryTexts` 를 본다. 가림은 그 기억의 데이터 key(`memory.data_key_id`)로 봉인하고 AAD 는 `memory:<id>:profile_hold:<scope>:<owner>` 다(`<owner>` 는 USER 범위면 owner_user_id). KEK 가 없는 설치는 평문, 켜졌는데 봉인 못 하면 저장 거절(`MEMORY_ENCRYPTION_UNAVAILABLE`). 풀지 못한 가림은 "낡은 가림" 처럼 다룬다.
- `memory.domain.entity.Memory` 는 482줄이고 파일 상한은 500줄이다. 가림은 엔티티 칸으로 매핑하지 말고 `memory.userprofile.infra.UserProfileRepository` 처럼 네이티브 쿼리 저장소(`memory.profilehold.infra.MemoryProfileHoldRepository`)로 읽고 쓴다. 엔티티 저장이 옛 값으로 덮을 일이 없다.

## 패키지와 파일 길이

- `memory/application` 바로 아래 클래스가 이미 30개(상한 30)다. 이 계획이 만드는 `memory` 쪽 새 클래스(가림 값, 코덱, 저장소, 실행용 읽기, 다시 붙이기)는 하위 패키지 `memory.profilehold`(`application`, `domain`, `infra`, `memory.maintenance` 와 같은 꼴)에 둔다. 아래 파일 경로의 `memory/profilehold/application/MemoryProfileHolds.java` 같은 자리는 `memory/profilehold/application/` 으로 바꿔 읽는다.
- 500줄 상한에 가까운 파일: `MemoryMerges`(499), `ProactiveCheckService`(498), `ProactiveCheckRun`(490), `MemoryForgetting`(486), `MemoryService`(482), `Memory`(482). 이 파일에는 새 클래스를 부르는 몇 줄만 더하고 로직은 새 클래스에 둔다. 줄이 모자라면 같은 파일의 기존 코드를 이동만 하는 커밋으로 먼저 나눈다.

## 테스트 자리

- H2 통합 테스트(`@BackendIntegrationTest`)는 `backend/app/src/test/java` 에 두고 `:app:test` 로 돌린다. `backend/core/src/test` 에는 스프링 없는 단위 테스트만 둔다. 아래 경로의 `backend/core/src/test` 통합 테스트는 `backend/app/src/test` 로 바꿔 읽는다.
- 테스트 DB 는 엔티티로 스키마를 만든다. `memory.profile_hold` 는 `core/src/testFixtures/resources/memory-profile-hold-column.sql` 이 더한다(phase 01).

## 의도 메모

- 가림 모양: `{"version":1,"revision":N,"segments":[{"field":"name"|null,"text":"..."}],"title":"...","summary":"...","resolved":["name"]}` 또는 `{"version":1,"revision":N,"unsplit":true}`. `field` 가 null 인 조각이 나머지 조각이다. 조각을 차례대로 이으면 원문이다.
- 가림이 "지금 유효함" 은 `revision == memory.revision()` 이고 `unsplit` 이 아니며 풀렸을 때다.
- 기억 목록과 버전 기록은 원문을 낸다. 이 phase 는 화면 응답을 바꾸지 않는다.

## 작업 항목

### 1. 마이그레이션

`V20261206142800__memory_profile_hold.sql`: `ALTER TABLE memory ADD COLUMN profile_hold TEXT NULL COMMENT '...'`. 주석에 뜻, 봉인, 운영 조회 계정에 주지 않음을 적는다.

### 2. 도메인 `memory.profilehold.domain.MemoryProfileHold`

record 와 `Segment(String field, String text)`. 메서드: `stale(int revision)`, `heldFields()`(field 가 있는 조각의 칸 키 집합), `visibleText()`(field 가 null 인 조각을 이은 글), `whole()`(나머지 조각에 공백과 문장 부호 밖의 글자가 없음), `withoutField(key)`, `withResolved(key)`. 칸 키는 `memory.userprofile.domain.UserProfileField` 의 키 다섯(`name`, `tone`, `place`, `dates`, `work`)이지만 `memory` 가 `memory.userprofile` 을 부르지 않도록 글로 둔다.

### 3. 코덱과 저장소

- `memory.profilehold.infra.MemoryProfileHoldCodec`(JSON 읽고 쓰기, version 검사)
- `memory.profilehold.infra.MemoryProfileHoldRepository`: `findHold(id)`, `findHolds(Collection<Long> ids)`(번호와 저장 글, 데이터 key), `storeHold(id, text)`, `clearHold(id)`, `heldIdsOf(ownerUserId)`.
- `memory.profilehold.application.MemoryProfileHolds`(공개 서비스): `holdsOf(Collection<Memory>) -> Map<Long, MemoryProfileHold>`(풀지 못하면 `unreadable` 표시를 가진 값), `write(Memory, MemoryProfileHold)`, `clear(Memory)`. 봉인과 풀기는 기억 본문과 같은 key 경로를 쓴다.

### 4. 문서

`backend/docs/data-schema.md` 의 `memory` 표 절과 본문 암호화 표에 `memory.profile_hold` 를 더하고 운영 조회 계정 권한에서 뺄 칸으로 적는다. 계기 `PROFILE_SEED` 를 `trigger_type` 과 `writes_allowed` 목록에 더한다. 운영 조회 계정 권한 요청은 PR 본문의 남은 일에 적어 코디네이터가 운영 저장소로 넘긴다.

### 5. 테스트 `backend/core/src/test/java/com/bifos/assistant/memory/domain/MemoryProfileHoldTest.java`(단위)와 `backend/app/src/test/java/com/bifos/assistant/memory/MemoryProfileHoldTest.java`(통합)

- 봉인한 가림을 다시 읽으면 같은 값이고, 저장한 글은 원문이 아니다(KEK 켠 설정)
- 다른 기억 번호로 옮긴 암호문은 풀리지 않는다(AAD)
- `visibleText`, `whole`, `withoutField`, `stale` 단위 판정

## 검증

```bash
cd backend && orch slot heavy -- ./gradlew :core:test --tests 'com.bifos.assistant.memory.domain.MemoryProfileHoldTest' :app:test --tests 'com.bifos.assistant.memory.MemoryProfileHoldTest'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/core/src/main/resources/db/migration/V20261206142800__memory_profile_hold.sql` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/memory/profilehold/domain/MemoryProfileHold.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/memory/profilehold/infra/MemoryProfileHoldCodec.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/memory/profilehold/infra/MemoryProfileHoldRepository.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/memory/profilehold/application/MemoryProfileHolds.java` | 신규 |
| `backend/core/src/test/java/com/bifos/assistant/memory/domain/MemoryProfileHoldTest.java` | 신규 |
| `backend/app/src/test/java/com/bifos/assistant/memory/MemoryProfileHoldTest.java` | 신규 |
| `backend/core/src/testFixtures/resources/memory-profile-hold-column.sql` | 신규 |
| `backend/core/src/testFixtures/resources/application-test.yml` | 수정 (보충 SQL) |
| `backend/docs/data-schema.md` | 수정 |
| `docs/features/memory/user-profile/tasks/pr2-move-from-memory/index.json` | 수정 (current_phase) |
