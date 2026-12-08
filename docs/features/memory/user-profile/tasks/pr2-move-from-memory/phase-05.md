# Phase 05. 확인과 고침, 지우기에서 기억의 칸 조각을 지운다

**Execution profile**: deep

## 목표

확인 전(`PENDING`) 칸을 확인하거나 고치거나 지우면 그 칸 조각을 기억에서 지운다. 건너뛰기와 기억 화면의 고침, 지움은 프로필을 바꾸지 않는다.

**범위 외**: 화면(PR3).

## 컨텍스트

**요구사항**: REQ7, REQ9

**근거 문서**: `docs/features/memory/user-profile/design.md` 의 "확인과 고침, 지우기, 건너뛰기(PR2)" 표와 "칸 조각 지우기" 1~3단계, "실패와 일관성" 의 동시 쓰기.

- 부르는 쪽: `memory.userprofile.application.UserProfileService` 의 `change`(화면 `PATCH`, 대화 도구 `user_profile_update`), `confirm`. 대화 도구는 `mcp` 의 `user_profile_update` 구현을 찾는다.
- 보관은 `memory.application.MemoryArchiving`, 본문 고침 revision 은 `memory.application.MemoryRevisionWriter`. 바뀐 까닭은 `profile:moved` 다(`backend/docs/data-schema.md` 의 바뀐 까닭 목록에 더한다).

## 패키지와 파일 길이

- `memory/application` 바로 아래 클래스가 이미 30개(상한 30)다. 이 계획이 만드는 `memory` 쪽 새 클래스(가림 값, 코덱, 저장소, 실행용 읽기, 다시 붙이기)는 하위 패키지 `memory.profilehold`(`application`, `domain`, `infra`, `memory.maintenance` 와 같은 꼴)에 둔다. 아래 파일 경로의 `memory/profilehold/application/MemoryProfileHolds.java` 같은 자리는 `memory/profilehold/application/` 으로 바꿔 읽는다.
- 500줄 상한에 가까운 파일: `MemoryMerges`(499), `ProactiveCheckService`(498), `ProactiveCheckRun`(490), `MemoryForgetting`(486), `MemoryService`(482), `Memory`(482). 이 파일에는 새 클래스를 부르는 몇 줄만 더하고 로직은 새 클래스에 둔다. 줄이 모자라면 같은 파일의 기존 코드를 이동만 하는 커밋으로 먼저 나눈다.

## 테스트 자리

- H2 통합 테스트(`@BackendIntegrationTest`)는 `backend/app/src/test/java` 에 두고 `:app:test` 로 돌린다. `backend/core/src/test` 에는 스프링 없는 단위 테스트만 둔다. 아래 경로의 `backend/core/src/test` 통합 테스트는 `backend/app/src/test` 로 바꿔 읽는다.
- 테스트 DB 는 엔티티로 스키마를 만든다. `memory.profile_hold` 는 `core/src/testFixtures/resources/memory-profile-hold-column.sql` 이 더한다(phase 01).

## 가림 동시 쓰기 규칙

- 가림을 쓰는 모든 경로(비서 고침, 칸 조각 지우기, 처음 나누기와 다시 나누기 적기)는 기억 줄을 `MemoryRepository.findByIdForUpdate` 로 잠근 **뒤에** 가림을 다시 읽고 revision 을 다시 확인한다. 잠그기 전에 읽어 둔 가림으로 쓰지 않는다. 예: 비서 고침이 미리 읽은 가림으로 구절을 다시 붙이면 그 사이 확인으로 지운 호칭을 되살린다(REQ9 위반). 다시 나누기가 모델 입력 때 읽은 가림으로 덮으면 `resolved` 를 잃는다.
- 기억을 보관하거나 지울 때 가림도 지운다. 보관한 기억이 낡은 가림으로 남아 다시 나누기 대상이 되지 않게 한다.

## 의도 메모

- `UserProfileService.resolve`(설계의 이름) 한 곳이 처리한다. `change` 와 `confirm` 은 바뀌는 칸이 `PENDING` 이었으면 이것을 부른다.
- 칸 조각 지우기: 프로필 줄을 잠근 뒤 `memoryIds` 의 기억을 번호 순으로 잠근다. 기억마다 (1) 가림이 없거나 그 칸이 없으면 건너뜀 (2) 낡은 가림이면 `resolved` 에 칸을 더하고 끝 (3) 아니면 그 칸이 아닌 조각을 이어 붙여, 남는 글이 없으면 보관, 있으면 본문을 고치는 revision(`profile:moved`)을 남기고, 남은 가린 칸이 없으면 제목과 요약을 가림의 값으로 바꾸고 가림을 지운다. 남은 가린 칸이 있으면 제목과 요약은 두고 가림의 `segments` 와 `revision` 을 새 값으로 바꾼다.
- 한 트랜잭션이다. 기억 고침이 실패하면 프로필도 바뀌지 않는다.
- `UserProfileService.java` 는 220줄이다. 조각 지우기는 새 클래스(예: `UserProfileMemoryRelease`)로 둔다.

## critic 반영

- 보관할 때 가림을 지운다. 그래야 다시 나누기가 그 기억을 다시 가리지 않는다.
- `resolved` 처리를 다시 나누기(`UserProfileSeeding`)와 같은 함수로 연결한다.
- REQ13 사례: 확인, 고침, 지움, 건너뛰기 뒤마다 조립된 지시문과 `memory_search` 에 그 칸 값이 한 곳에서만 나오는지 함께 본다.

## 작업 항목

### 1. resolve 와 칸 조각 지우기

### 2. 테스트 `backend/core/src/test/java/com/bifos/assistant/memory/userprofile/UserProfileResolveTest.java`

설계 표의 각 줄:

- 확인: 칸이 `CONFIRMED`, whole 기억은 보관, 섞인 기억은 나머지만 남고 제목과 요약이 가림의 값
- 고침(화면 `PATCH`, 대화 `user_profile_update`): 새 값으로 `CONFIRMED`, 조각 지움
- 지움(`null`): 빈 칸, 조각이 기억에 돌아오지 않음(REQ9)
- 건너뛰기(`steps/{step}` `SKIPPED`): 칸 `PENDING`, 기억 그대로
- 기억 화면에서 그 기억을 고침: 프로필 그대로, 가림 낡음
- 기억 화면에서 그 기억을 지움: 프로필 `PENDING` 그대로
- 두 기억에 같은 칸 조각이 있으면 확인 한 번에 둘 다 지워짐
- 호칭과 직업이 섞인 기억에서 호칭만 확인하면 직업 조각은 가려진 채 남음
- 낡은 가림이면 `resolved` 에 칸이 남고 다시 나누기(phase 04)가 지움

## 검증

```bash
cd backend && orch slot heavy -- ./gradlew :core:test --tests 'com.bifos.assistant.memory.userprofile.*'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/core/src/main/java/com/bifos/assistant/memory/userprofile/application/UserProfileService.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/memory/userprofile/application/UserProfileMemoryRelease.java` | 신규 |
| `backend/core/src/test/java/com/bifos/assistant/memory/userprofile/UserProfileResolveTest.java` | 신규 |
| `backend/docs/data-schema.md` | 수정 (바뀐 까닭 `profile:moved`) |
| `backend/core/src/main/java/com/bifos/assistant/memory/userprofile/application/UserProfileSeeding.java` | 수정 (`resolved` 연결) |
| `docs/features/memory/user-profile/tasks/pr2-move-from-memory/index.json` | 수정 (current_phase) |
