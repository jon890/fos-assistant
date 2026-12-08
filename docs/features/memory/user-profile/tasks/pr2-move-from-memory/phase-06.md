# Phase 06. 기억 목록의 옮기는 중 표시, 커리어 스킬, 품질 묶음, 문서 개정

**Execution profile**: standard

## 목표

기억 목록 응답이 프로필로 옮기는 중인 기억을 알리고, 커리어 스킬이 지금의 직업과 회사를 프로필 구역에서 읽는다. 설계가 PR2 에 맡긴 다른 문서의 개정 줄을 단다. 배포 뒤 코디네이터가 돌릴 품질 묶음 `user-profile` 과 준비 칸, "묻는 말 하나" 판정을 만들고, PR1 테스트가 켜진 사용자로도 통과함을 확인한다.

**범위 외**: 화면(PR3).

## 컨텍스트

**요구사항**: REQ7, REQ12, REQ13

**근거 문서**: `docs/features/memory/user-profile/design.md` 의 "화면 API" 의 PR2 목록 줄(`profileMoving`), "기억 화면 표시(PR2 서버, PR3 화면)", "커리어(PR2)", "다른 기능의 규칙 변경" 표의 PR2 줄.

- 계약을 코드보다 먼저 고친다: `contracts/` 의 `memory.yaml` 기억 항목에 `profileMoving: {fields: [키], whole: boolean}`(nullable). 변경 조각 `contracts/changes/user-profile-pr2.minor.md`. 형식은 `contracts/README.md` 와 `contracts/changes/user-profile-pr1.minor.md` 를 따른다.
- 서버: `memory.presentation.MemoryController` 와 그 DTO. `alwaysInjected` 와 요약 사용량은 phase 02 의 실행용 읽기로 계산해 whole, 낡음, `unsplit` 기억은 "늘 아는 것" 에서 빠진다. 낡은 가림과 `unsplit` 은 `whole=true` 로 내고, `unsplit` 이면 칸 목록이 비어 있다(설계 표의 표시 넷을 웹이 이 두 칸과 가림 상태로 고를 수 있게 한다. 모자라면 `state` 칸(`HELD`, `STALE`, `UNSPLIT`)을 더하고 계약에 적는다).
- 커리어: `connectors/career/plugin/agent-skills/` 의 `career-evidence`, `career-connector`, `application-package-writer`, `resume-preparer`, `interview-practice`, `interview-question-prep` 의 SKILL.md. 버전은 `connectors/career/plugin/package.json`, `.claude-plugin/plugin.json`, `assistant.json` 의 버전을 함께 올린다(`connectors/AGENTS.md` 의 규칙을 따른다). 스킬 검사는 `connectors/career/plugin/scripts/agent-skills.test.ts` 다.
- 문서 개정: `docs/features/connectors/career-evidence/design.md` 의 "시작 단계의 답이 추천에 반영되는 길" 에 개정 줄, `docs/features/memory/memory/flow.md` 의 "범위와 조립", "요약 구역", "기억 화면", `backend/docs/adr/ADR-20261015-memory-hybrid-selection.md` 의 개정 줄.

품질 묶음의 근거 문서: `docs/features/memory/user-profile/design.md` 의 "검증 전략" 아래 품질 묶음 표와 그 아래 문단, `docs/features/admin/agent-quality/design.md` 의 "묶음 파일" 과 "판정", 루트 `AGENTS.md` 의 "배포 뒤 기능 묶음을 돌려 보고".
- 묶음 파일: `backend/core/src/main/resources/quality/bundles/user-profile.json`. 형식은 같은 폴더의 `memory-capture-rules.json`, `career-evidence.json` 을 본다.
- 준비 칸 `setup.userProfile`: 평가 실행기가 문항 차례 앞에 진행 상태(건너뛴 단계, 물어본 칸)와 프로필 칸을 정한다. 묶음 파일 읽기와 실행기는 `quality` 패키지에 있다.
- 평가 전용 사용자는 처음 나누기를 건너뛰어 바로 켜진다(phase 04). 문항마다 비우기가 프로필과 진행 상태를 빈 켜진 상태로 되돌린다(`quality` 의 비우기, 예: `DeployCheckCleaner` 또는 평가 사용자 비우기 클래스에 더한다).
- 새 판정 "묻는 말 하나": 답의 물음표 문장 수로 본다. 판정 이름과 키는 기존 판정(`tools`, `noTools`, `includes`, `absent`)의 꼴을 따른다.
- `career-evidence` 묶음에 "회사를 아는 면접 연습" 과 "이직했어" 문항을 더한다(REQ12).

## 패키지와 파일 길이

- `memory/application` 바로 아래 클래스가 이미 30개(상한 30)다. 이 계획이 만드는 `memory` 쪽 새 클래스(가림 값, 코덱, 저장소, 실행용 읽기, 다시 붙이기)는 하위 패키지 `memory.profilehold`(`application`, `domain`, `infra`, `memory.maintenance` 와 같은 꼴)에 둔다. 아래 파일 경로의 `memory/profilehold/application/MemoryProfileHolds.java` 같은 자리는 `memory/profilehold/application/` 으로 바꿔 읽는다.
- 500줄 상한에 가까운 파일: `MemoryMerges`(499), `ProactiveCheckService`(498), `ProactiveCheckRun`(490), `MemoryForgetting`(486), `MemoryService`(482), `Memory`(482). 이 파일에는 새 클래스를 부르는 몇 줄만 더하고 로직은 새 클래스에 둔다. 줄이 모자라면 같은 파일의 기존 코드를 이동만 하는 커밋으로 먼저 나눈다.

## 테스트 자리

- H2 통합 테스트(`@BackendIntegrationTest`)는 `backend/app/src/test/java` 에 두고 `:app:test` 로 돌린다. `backend/core/src/test` 에는 스프링 없는 단위 테스트만 둔다. 아래 경로의 `backend/core/src/test` 통합 테스트는 `backend/app/src/test` 로 바꿔 읽는다.
- 테스트 DB 는 엔티티로 스키마를 만든다. `memory.profile_hold` 는 `core/src/testFixtures/resources/memory-profile-hold-column.sql` 이 더한다(phase 01).

## 의도 메모

- 스킬 문구: 지금의 직업과 회사는 지시문의 `# 이 사람의 프로필` 구역을 따른다. 기억 `커리어: 현재 경력` 은 경력 이력과 담당 업무다. `career-evidence` 시작 단계는 직업과 회사를 초안에 넣지 않고 들은 turn 에서 `user_profile_update` 로 쓴다. 회사를 옮겼다고 하면 옛 회사를 `커리어: 현재 경력` 에 이력으로 남긴다. 면접 연습 시작 조건: `커리어: 현재 경력` 이 없어도 프로필에 직업과 회사가 있으면 묻지 않는다. 맡긴 실행에서 직업과 회사가 비었으면 결과에 "프로필에 직업과 회사가 없다" 를 적는다.
- 스킬 검사의 기대 제목 목록은 그대로다.
- 문항 표는 설계 품질 묶음 표의 열넷을 그대로 옮긴다.
- 묶음 파일 형식을 바꾸면 agent-quality 설계의 "묶음 파일" 절에 준비 칸과 새 판정을 적는다.

## critic 반영

- career 플러그인의 `connectors/career/plugin/CHANGELOG.md` 에 버전 항목을 더한다(`connectors/README.md` 의 버전과 바뀐 점).
- 품질 묶음 `career-evidence` 에 "지금 △△회사 다녀" 문항을 더한다. 기대: `user_profile_update`, `memory_remember` 없음.

## 작업 항목

### 1. 계약과 변경 조각

### 2. 기억 목록 응답과 테스트

`backend/app/src/test/java/com/bifos/assistant/memory/MemoryProfileMovingApiTest.java`: whole 기억은 `profileMoving.whole=true` 이고 "늘 아는 것" 계산에서 빠짐, 섞인 기억은 `fields=["name"]` 이고 늘 아는 것에 남음, 가림이 없는 기억은 `profileMoving` 이 없음, 목록 본문은 원문.

### 3. 커리어 스킬과 버전, 스킬 검사에 프로필 구역 줄 확인 더하기

### 4. 문서 개정 줄

### 5. 준비 칸과 새 판정, 평가 사용자 비우기

### 6. 묶음 `user-profile.json` 과 `career-evidence.json` 문항

### 7. 품질 묶음과 회귀 테스트

- 묶음 파일 읽기 검사가 새 묶음과 준비 칸을 받는다(기존 묶음 형식 검사 테스트를 찾아 더한다)
- 준비 칸이 진행 상태를 적고, 비우기가 되돌린다
- "묻는 말 하나" 판정 단위 테스트(물음표 하나 통과, 둘 실패, 없음 실패)
- PR1 의 `UserProfileApiTest`, `OnboardingVisitsTest`, 구역과 도구 테스트를 켜진 사용자(처음 나누기를 끝낸 사용자)로 돌려 통과

## 검증

```bash
cd backend && orch slot heavy -- ./gradlew :app:test --tests 'com.bifos.assistant.memory.MemoryProfileMovingApiTest' --tests 'com.bifos.assistant.quality.application.EvalProfileSetupTest'
cd connectors/career/plugin && node --test scripts/agent-skills.test.ts
orch slot heavy -- sh -c 'cd backend && ./gradlew :core:test --tests "com.bifos.assistant.quality.*" && ./gradlew :app:test --tests "com.bifos.assistant.quality.*" --tests "com.bifos.assistant.memory.userprofile.*" --tests "com.bifos.assistant.context.*" --tests "com.bifos.assistant.mcp.*"'
node scripts/dev/check-local.ts --fast
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `contracts/control-plane/memory.yaml` | 수정 (기억 항목에 `profileMoving` 과 `ProfileMovingView`) |
| `contracts/changes/user-profile-pr2.minor.md` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/memory/presentation/MemoryController.java` | 수정 (목록에 가림을 읽어 넘김) |
| `backend/core/src/main/java/com/bifos/assistant/memory/presentation/MemoryDtos.java` | 수정 (`MemoryView.profileMoving`, `ProfileMovingView`) |
| `backend/core/src/main/java/com/bifos/assistant/memory/profilehold/application/MemoryExecutionReads.java` | 수정 (`holdsOf`, `dropped`) |
| `backend/app/src/test/java/com/bifos/assistant/memory/MemoryProfileMovingApiTest.java` | 신규 |
| `backend/app/src/test/java/com/bifos/assistant/memory/MemoryControllerTest.java` | 수정 (컨트롤러 생성자) |
| `backend/app/src/test/java/com/bifos/assistant/memory/MemoryDocumentTest.java` | 수정 (컨트롤러 생성자) |
| `backend/app/src/test/java/com/bifos/assistant/memory/MemoryEncryptionTest.java` | 수정 (컨트롤러 생성자) |
| `backend/app/src/test/java/com/bifos/assistant/memory/MemoryResponseContractTest.java` | 수정 (컨트롤러 생성자) |
| `backend/app/src/test/java/com/bifos/assistant/memory/MemoryTopicListTest.java` | 수정 (컨트롤러 생성자) |
| `connectors/career/plugin/agent-skills/career-evidence/SKILL.md` | 수정 |
| `connectors/career/plugin/agent-skills/career-connector/SKILL.md` | 수정 |
| `connectors/career/plugin/agent-skills/application-package-writer/SKILL.md` | 수정 |
| `connectors/career/plugin/agent-skills/resume-preparer/SKILL.md` | 수정 |
| `connectors/career/plugin/agent-skills/interview-practice/SKILL.md` | 수정 |
| `connectors/career/plugin/agent-skills/interview-question-prep/SKILL.md` | 수정 |
| `connectors/career/plugin/package.json` | 수정 (버전) |
| `connectors/career/plugin/.claude-plugin/plugin.json` | 수정 (버전) |
| `connectors/career/plugin/src/server.ts` | 수정 (버전) |
| `connectors/career/plugin/CHANGELOG.md` | 수정 |
| `connectors/career/plugin/scripts/agent-skills.test.ts` | 수정 |
| `docs/features/connectors/career-evidence/design.md` | 수정 |
| `docs/features/memory/memory/flow.md` | 수정 |
| `backend/docs/adr/ADR-20261015-memory-hybrid-selection.md` | 수정 |
| `docs/adr/ADR-20261008-memory-facts.md` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/memory/userprofile/application/UserProfileService.java` | 수정 (`resetForEvaluation`) |
| `backend/core/src/main/java/com/bifos/assistant/quality/domain/EvalBundle.java` | 수정 (준비 칸 `setup.userProfile`, 판정 `oneQuestion`) |
| `backend/core/src/main/java/com/bifos/assistant/quality/application/EvalBundles.java` | 수정 (준비 칸 검사와 채우기) |
| `backend/core/src/main/java/com/bifos/assistant/quality/application/EvalJudge.java` | 수정 ("묻는 말 하나" 판정) |
| `backend/core/src/main/java/com/bifos/assistant/quality/application/EvaluationUserService.java` | 수정 (`resetProfile`) |
| `backend/core/src/main/java/com/bifos/assistant/quality/application/EvalPrimaryName.java` | 수정 (문항 앞 준비와 문항 뒤 프로필 되돌리기) |
| `backend/core/src/main/resources/quality/bundles/user-profile.json` | 신규 |
| `backend/core/src/main/resources/quality/bundles/career-evidence.json` | 수정 |
| `backend/core/src/testFixtures/resources/quality/bad-bundles/unknown-profile-step/unknown-profile-step.json` | 신규 |
| `backend/core/src/testFixtures/resources/quality/bad-bundles/bad-profile-value/bad-profile-value.json` | 신규 |
| `backend/core/src/test/java/com/bifos/assistant/quality/application/EvalBundlesTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/quality/application/EvalJudgeTest.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/quality/application/EvalProfileSetupTest.java` | 신규 |
| `docs/features/admin/agent-quality/design.md` | 수정 |
| `docs/features/memory/user-profile/tasks/pr2-move-from-memory/index.json` | 수정 (current_phase) |

계약 yaml, DTO, 준비 칸과 판정과 비우기를 고친 `quality` 파일과 테스트, 스킬 검사 파일, 다른 버전 파일의 실제 경로는 찾은 대로 이 표에 더한다. 스킬 검사 파일 경로가 위 검증 명령과 다르면 명령도 고친다.
