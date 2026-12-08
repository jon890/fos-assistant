# Phase 04. 처음 나누기와 다시 나누기 실행

**Execution profile**: deep

## 목표

배포 뒤 사용자마다 한 번, 모델이 기억 글을 칸별 조각으로 나누고 Control Plane 이 검사해 가림과 미리 채운 값을 적은 뒤 그 사용자의 프로필을 켠다(`seed.state = DONE`). 사용자가 기억 화면에서 고쳐 낡은 가림은 같은 실행기가 다시 나눈다.

**범위 외**: 확인 흐름(phase 05), 기억 목록 표시와 품질 묶음(phase 06).

## 컨텍스트

**요구사항**: REQ7, REQ12, REQ13

**근거 문서**: `docs/features/memory/user-profile/design.md` 의 "처음 나누기(PR2)" 0~6단계와 아래 목록, "다시 나누기" 단락, "켜지는 때(PR1, PR2)", "실패와 일관성" 의 처음 나누기 도중, 설계 DECISION9, DECISION14. 실행 방식은 `docs/adr/ADR-20261204-memory-job-runs.md`.

따를 지금 코드:

- 실행기 틀: `proactive.organize.application.MemoryOrganizeRunner`(한 차례, 도는 실행 확인, 바쁜 사용자 건너뛰기, 판정 plugin, `DeployIntake.admitAuto`, 하루 시도 상한 3)와 `proactive.seed.application.KnowledgeSeedRunner`(사용자마다 한 번)
- 계기: `proactive.check.domain.type.CheckTrigger` 에 `PROFILE_SEED` 를 더하고 `MEMORY_JOBS`, `BACKGROUND_JOBS` 에 넣는다. `trigger_type` 칸은 16자라 12자는 들어간다. 계기를 쓰는 switch 와 집합(`ProactiveCheckRun.instructions/input/answer`, `ProactiveCheckGuard`, `McpController` 의 기억 작업 도구 판정)을 모두 찾는다. PROFILE_SEED 는 도구를 하나도 받지 않는다
- 여는 자리: `proactive.check.application.ProactiveCheckService.startMemoryOrganize` 옆에 `startProfileSeed`
- 결과 블록 읽기: `proactive.check.application.TaskSuggestResults` 와 `proactive.check.domain.SuggestionBlock` 의 모양을 따른다. 버리는 session, 답을 대화에 남기지 않음(`results.quietAnswer`, `silentAnswer`)
- 지시 글: `proactive.check.application.ProactiveCheckInstructions` 에 `PROFILE_SEED_RULES`. 칸 정의는 `docs/features/memory/user-profile/spec.md` 의 프로필의 칸 절, 칸이 아닌 것(가족의 생일, 보고 싶은 회사, 옛 회사 경력)
- 입력: 후보 기억을 번호 순으로 `seed.cursor` 뒤부터 한 번에 50개 또는 30,000자까지, 앞 시도에서 다시 볼 기억(`seed.retry`)을 앞에. 번호, revision, 제목, 요약, 본문을 `shared.util.ExternalData.wrap` 으로 감싼다
- 진행 상태: `memory.userprofile.domain.UserProfileProgress.Seed` 에 `startedAt`, `retry`(기억 번호와 시도 수), `recheckDone` 같은 칸을 더한다. `UserProfileCodec` 이 읽고 쓴다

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

- 모델 출력은 구절(`quotes`: 칸 키와 본문에서 그대로 옮긴 글), 칸 값(`values`), 칸 구절을 뺀 제목과 요약이다. 글자 위치는 받지 않는다. 코드가 본문에서 구절을 앞에서부터 찾아 겹치지 않는 구간으로 자르고 나머지 조각을 만든다.
- 결과 검사와 적기는 `memory.userprofile.application.UserProfileSeeding`(새 클래스)에 둔다. 실행기는 `proactive` 에 둔다(`proactive` 가 `memory` 보다 위다). 패키지 의존 방향은 `PackageLayoutRules`/ArchUnit 검사가 본다.
- 적기는 한 트랜잭션: 프로필 줄 잠금(`UserProfileRepository.lockUser`) 다음 기억 줄을 번호 순으로 잠근다. 칸 값은 `UserProfileValues.check` 를 지난 값 가운데 기억 갱신 시각이 가장 늦은 것으로 `PENDING` 칸을 채우고 `memoryIds` 와 `sourceUpdatedAt` 을 적는다. 값이 검사를 통과하지 못한 칸은 그 조각을 나머지(`field=null`)로 바꾼다.
- 세 번 실패한 기억은 `{revision, unsplit:true}`.
- 후보: USER 범위, ACCEPTED, 대체되지 않음, 풀림이고 `MemoryTopics.personal` 이거나 ALWAYS 인 줄(모든 collection). 평가 전용 사용자(`quality` 의 평가 사용자 판정을 찾는다)이거나 후보가 없으면 모델 없이 `DONE`.
- 온보딩 접속 API(`UserProfileOnboarding` 의 visit)도 진행 상태가 NULL 인 사용자를 만나면 후보 수를 세어 0 이면 그 자리에서 `DONE` 으로 적는다.
- 다시 나누기: 가림이 낡은 기억(revision 다름)을 차례마다 찾아 같은 계기로 그 기억만 다시 나눈다. 프로필 값은 바꾸지 않는다. 앞 가림에 있던 칸만 가린다. 앞 칸 구절이 없어졌으면 그 칸을 뺀다. 가린 칸이 남지 않으면 가림을 지운다. `resolved` 에 칸이 있으면 그 조각을 바로 지운다(phase 05 의 칸 조각 지우기와 같은 함수를 쓰도록 이 phase 에서 그 함수의 자리만 만들어 두어도 된다).
- 설정 스위치: `MemoryOrganizeProperties.enabled` 를 같이 따른다(새 설정을 만들지 않는다). 다르게 해야 하면 커밋 메시지에 까닭을 적는다.
- 하루 정리 지시(`ProactiveCheckInstructions.MEMORY_ORGANIZE_RULES`)에 설계 "기억 저장 기준의 변경(PR1)" 마지막에서 둘째 목록 줄의 프로필 칸 줄을 더한다. 하루 정리 지시는 사용자마다 바뀌지 않으므로 꺼진 사용자도 받지만, 정리는 가림이 있는 기억을 보지 않는다.

## critic 반영

- 다시 나누기 대상: 보관하지 않은 ACCEPTED 기억 가운데 가림이 낡았거나 풀지 못한(`MemoryProfileHolds.UNREADABLE`) 기억이다. 풀지 못한 가림은 앞 칸을 모르므로 다섯 칸 모두를 대상으로 다시 나눈다. KEK 가 없을 때 평문으로 적은 가림을 기억 본문 이관 뒤 풀지 못하는 경우도 이 길로 돌아온다.
- 다시 나누기 입력은 실행용 읽기(phase 02)를 거치지 않고 원문을 읽는다.
- `PROFILE_SEED` 는 도구를 하나도 받지 않는다. `McpController` 의 기억 작업 도구 판정(`MEMORY_ORGANIZE` 만 기억 도구로 좁히는 자리)에서 `PROFILE_SEED` 는 빈 허용 목록이고 테스트로 본다.
- 평가 사용자 판정은 `user.domain.AppUser.evaluation()` 을 쓴다. `quality` 패키지를 부르지 않는다(rule-3).
- 적기는 ACCEPTED 이고 보관하지 않은 기억만 가린다.

## 작업 항목

### 1. 계기, 지시, 입력, 결과 블록 읽기

### 2. `UserProfileSeeding` 의 검사와 적기, 다시 나누기 적기

### 3. `proactive.profileseed.application.ProfileSeedRunner`(이름은 구현자 판단) 실행기와 스케줄

### 4. visit 의 NULL 처리와 평가 사용자

### 5. 테스트 `backend/app/src/test/java/com/bifos/assistant/memory/userprofile/UserProfileSeedingTest.java` 와 실행기 테스트 `ProfileSeedRunnerTest`

가짜 Hermes 의 결과 블록으로:

- 본문에 없는 구절, 겹치는 구절 거절 → retry
- 세 번 실패한 기억이 `unsplit` 이고 실행에서 빠짐
- 시작 뒤 바뀐 기억 한 번 더
- 같은 칸 값이 다른 두 기억이면 가장 최근 값으로 채우고 `memoryIds` 에 둘 다
- 기억이 없는 사용자는 모델 없이 바로 `DONE`, 평가 사용자도 `DONE`
- "커리어: 현재 경력" 의 "지금 ○○회사 백엔드 개발자" 조각이 `work` 로 가고 경력 이력 문장은 나머지로 남는 사례(REQ12)
- 다시 나누기가 앞 칸만 가리고 새로 쓴 다른 칸 구절은 가리지 않음
- 실행이 실패하면 `seed.attempts` 가 늘고 프로필은 꺼진 채

## 검증

```bash
cd backend && orch slot heavy -- ./gradlew :app:test --tests 'com.bifos.assistant.memory.userprofile.*' --tests 'com.bifos.assistant.proactive.*' --tests 'com.bifos.assistant.mcp.*'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/core/src/main/java/com/bifos/assistant/proactive/check/domain/type/CheckTrigger.java` | 수정 (`PROFILE_SEED`, 기억 작업과 배경 작업 묶음) |
| `backend/core/src/main/java/com/bifos/assistant/proactive/check/application/ProactiveCheckInstructions.java` | 수정 (`PROFILE_SEED_RULES`, 하루 정리 지시의 프로필 칸 줄) |
| `backend/core/src/main/java/com/bifos/assistant/proactive/check/application/ProactiveCheckRun.java` | 수정 (지시, 입력, 답) |
| `backend/core/src/main/java/com/bifos/assistant/proactive/check/application/ProactiveCheckService.java` | 수정 (`startKnowledgeSeed` 를 계기를 받는 `startMemoryJob` 으로 바꿈, 500줄 상한 때문) |
| `backend/core/src/main/java/com/bifos/assistant/proactive/check/application/ProactiveCheckGuard.java` | 수정 (도는 처음 나누기도 풀지 못한 session 을 막음) |
| `backend/core/src/main/java/com/bifos/assistant/proactive/check/application/ProfileSeedTurns.java` | 신규 (입력과 결과 넘기기, 실행 중 묶음) |
| `backend/core/src/main/java/com/bifos/assistant/proactive/organize/application/ProfileSeedRunner.java` | 신규 (실행기와 스케줄) |
| `backend/core/src/main/java/com/bifos/assistant/proactive/seed/application/KnowledgeSeedRunner.java` | 수정 (`startMemoryJob` 호출) |
| `backend/core/src/main/java/com/bifos/assistant/mcp/presentation/McpController.java` | 수정 (`PROFILE_SEED` 는 빈 허용 목록) |
| `backend/core/src/main/java/com/bifos/assistant/memory/userprofile/application/UserProfileSeeding.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/memory/userprofile/application/dto/SeedBatch.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/memory/userprofile/domain/UserProfileSeedBlock.java` | 신규 (결과 블록 읽기와 구절 자르기) |
| `backend/core/src/main/java/com/bifos/assistant/memory/userprofile/domain/UserProfileProgress.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/memory/userprofile/infra/UserProfileCodec.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/memory/userprofile/application/UserProfileService.java` | 수정 (잠금과 읽고 쓰기를 같은 패키지에 엶) |
| `backend/core/src/main/java/com/bifos/assistant/memory/userprofile/application/UserProfileOnboarding.java` | 수정 |
| `backend/core/src/main/resources/application.yml` | 수정 (`assistant.memory-organize.profile-seed-cron`) |
| `backend/core/src/testFixtures/resources/application-test.yml` | 수정 (`assistant.memory-organize.profile-seed-cron`) |
| `docs/features/proactive/proactive/flow.md` | 수정 (진입점 이름과 계기) |
| `backend/app/src/test/java/com/bifos/assistant/memory/userprofile/UserProfileSeedingTest.java` | 신규 |
| `backend/app/src/test/java/com/bifos/assistant/proactive/ProfileSeedRunnerTest.java` | 신규 |
| `backend/app/src/test/java/com/bifos/assistant/memory/userprofile/UserProfileApiTest.java` | 수정 (꺼진 사용자 시나리오에 나눌 기억을 둠) |
| `backend/app/src/test/java/com/bifos/assistant/mcp/McpKnowledgeToolTest.java` | 수정 (`PROFILE_SEED` 빈 허용 목록) |
| `docs/features/memory/user-profile/tasks/pr2-move-from-memory/index.json` | 수정 (current_phase) |
| `backend/app/src/test/java/com/bifos/assistant/architecture/StoredEnumNamesTest.java` | 수정 (`PROFILE_SEED`) |
| `backend/core/src/main/java/com/bifos/assistant/memory/profilehold/application/MemoryHeldRelease.java` | 신규 (칸 조각 지우기. 다시 나누기의 `resolved` 와 phase 05 의 확인이 함께 쓴다) |
| `backend/core/src/main/java/com/bifos/assistant/memory/application/MemoryRevisionWriter.java` | 수정 (`reviseForProfile`, 바뀐 까닭 `profile:moved`) |
