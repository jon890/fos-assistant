# Phase 05. 묶음 문항이 선언한 연결이 있을 때만 돌고, 문서가 지금 동작을 갖는다

**Execution profile**: standard

## 목표

평가 묶음 형식에 문항 조건 `requires` 와 자리 값 `{declaredTaskInstruction}` 을 더하고 `spending-review` 묶음 파일을 둔다. 지금 동작 문서와 데이터 문서, 설계의 선언 예(R41 도구 이름)와 직전 실행 시각 규칙(R40)을 맞춘다. 끝나면 이 계획 폴더를 지운다.

**범위 외**: 묶음의 리뷰 내용 판정(fos-accountbook 스크립트 테스트와 배포 뒤 사람 왕복).

## 컨텍스트

**요구사항**: REQ1

**근거 문서**: `docs/features/spending-review/design.md` 의 「묶음 문항」, `docs/features/agent-quality/design.md` 의 「묶음 파일」

- 묶음 형식 검사는 `quality/application/EvalBundles.java`(`SLOTS`, `fill`, `validate`)가, 자리 값 채우기는 `EvalRunner.slots`(483줄, 상한 500줄)가 한다. 자리 채우기를 새 클래스 `EvalSlots` 로 옮겨 `EvalRunner` 가 상한을 넘지 않게 한다. 옮기는 커밋과 동작을 바꾸는 커밋을 나눈다.
- 묶음 파일은 `backend/src/main` 아래라 서비스 이름을 쓰지 못한다(`test/repo/connector-neutral.test.ts`).
- 도구 이름(R41): 목표 읽기 `get_monthly_goals`, 목표 저장 `update_monthly_goals`, 목표 대비 진행 `get_goal_progress`, 시각 당시 합계 `get_budget_total_as_of`, 브리핑 줄 `get_briefing_lines`.

## 작업 항목

### 1. 묶음 형식

- `EvalBundle.EvalQuestion` 에 선택 칸 `requires`(`{"declaration": "scheduled_tasks"}`). 아는 선언 이름만 받고 모르면 기동을 멈춘다.
- `SLOTS` 에 `declaredTaskInstruction`. `EvalSlots` 가 평가 사용자의 `READY` 연결(`ConnectorConnectionService.catalog` 의 `myStatus`) 가운데 `ConnectorManifests.find` 로 읽은 선언에 정기 작업이 있는 첫 플러그인의 첫 선언 `instruction` 으로 채운다. 요약(`ConnectorSummary`)에는 정기 작업이 없어 선언을 따로 읽는다.
- `EvalRunner` 는 `requires` 를 채우지 못한 문항을 자리 값이 빈 문항처럼 「건너뜀」 으로 적는다.

### 2. `backend/src/main/resources/quality/bundles/spending-review.json` 신규

문항 하나: `requires` 정기 작업, 글 `{declaredTaskInstruction}`. 판정은 평가 날짜와 답의 표현에 흔들리지 않게 답이 비지 않았고 맡기기나 도구 호출이 있었는지(`tools` 나 `check`)로 본다. 「마감 전」 은 발화 날짜(spec DECISION14)에 따라 쓰지 않을 수 있어 판정에 쓰지 않는다. 리뷰 내용은 fos-accountbook 테스트와 배포 뒤 사람 왕복이 본다.

### 3. 테스트

`EvalBundlesTest` 에 `requires` 형식 검사와 자리 값 사례, `EvalRunnerTest` 에 연결이 없으면 건너뜀인 사례를 더한다. `EvalQuestion` 의 기존 생성자를 남겨 `AnswerQualityJudgeTest` 등을 고치지 않는다.

### 4. 문서

- `docs/features/schedule.md`: 「작업」 에 연결이 만든 작업(만들기, 멈춤과 다시 켬, 매일 돌기, 발화 경로, 실행 시각 두 줄과 설정 세대)을 짧게 적고 설계를 가리킨다.
- `backend/docs/data-schema.md`: `task` 의 세 칸과 유일 색인, `connector_connection.settings_changed_at`.
- `docs/features/spending-review/design.md`: R40 으로 「발화」 의 입력 행에 설정 세대 규칙, 「책임과 경계」 끝의 「`task` 에 컬럼 셋」 문장과 「`task` 의 새 컬럼」 절에 `connector_connection.settings_changed_at`, AB5 의 맞출 것 칸, 「실패와 일관성」 의 「가족 선택 안내만 남긴 발화도 기준이 된다」 줄을 고친다. R41 로 선언 예(`briefing: {tool: "get_briefing_lines"}`), AB4 의 세 도구(`get_monthly_goals`, `update_monthly_goals`, `get_goal_progress`), AB10 의 `get_budget_total_as_of` 를 적는다. 「지금 구조」 의 #954 「아직 열림」 을 머지됨으로 고친다.
- `docs/features/spending-review.md` 의 「아직 구현하지 않았다」 가운데 이 PR 이 만든 것(연결이 만든 정기 작업)을 지금 동작으로 고친다.
- `docs/features/agent-quality/design.md` 의 「묶음 파일」 에 `requires` 와 새 자리 값을 한 줄로 더한다.
- `docs/features/spending-review/tasks/plugin-routines/` 를 지운다.

## 검증

```bash
cd backend && ./gradlew test --tests '*EvalBundlesTest' --tests '*EvalRunnerTest'
node --test test/repo/connector-neutral.test.ts test/repo/doc-files.test.ts
node scripts/dev/check-local.ts --fast
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/quality/application/EvalSlots.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/quality/application/EvalRunner.java` | 수정 (자리 채우기 옮김, 조건 건너뜀) |
| `backend/src/main/java/com/bifos/assistant/quality/application/EvalBundles.java` | 수정 (조건과 자리) |
| `backend/src/main/java/com/bifos/assistant/quality/domain/EvalBundle.java` | 수정 (문항 조건 칸) |
| `backend/src/main/resources/quality/bundles/spending-review.json` | 신규 |
| `backend/src/test/java/com/bifos/assistant/quality/application/EvalBundlesTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/quality/application/EvalRunnerTest.java` | 수정 |
| `docs/features/schedule.md` | 수정 |
| `backend/docs/data-schema.md` | 수정 |
| `docs/features/spending-review/design.md` | 수정 |
| `docs/features/agent-quality/design.md` | 수정 |
| `docs/features/spending-review.md` | 수정 |
