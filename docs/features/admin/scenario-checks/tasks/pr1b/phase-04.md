# Phase 04. 품질 화면의 시나리오 절

**Execution profile**: standard

## 목표

관리자가 품질 화면에서 시나리오 하나를 골라 실행하고, 실행 목록에서 실패한 단계의 기대와 관측, 중단 여부를 본다.

**범위 외**: 예약 실행 표시와 알림에서 결과 펼치기(PR5), 모델 호출 수 표시(PR1c).

## 컨텍스트

**요구사항**: REQ5, REQ6

**근거 문서**: `docs/features/admin/scenario-checks/spec.md`, `docs/features/admin/scenario-checks/design.md`

- 묶음 평가 절 `web/src/components/admin/quality-evals.tsx` 와 `quality-eval-row.tsx` 의 모양(첫 쪽 읽기, 도는 실행이 있으면 15초마다 다시 읽기, 시작 결과 안내 한 줄)을 따른다. 시나리오 절은 평가 사용자가 준비됐을 때 `quality-checks.tsx` 에서 묶음 평가 절 아래에 보인다.
- 웹 API 경로는 `web/src/app/api/admin/quality/evals/route.ts` 처럼 `callControlPlane` 으로 넘기고, POST 는 `rejectCrossOrigin` 과 `readJsonBody` 로 본문을 확인한다.
- 오류 문구는 `web/src/components/error-message.ts` 에 코드별로 둔다.

## 의도 메모

- 단계 상태 이름은 화면 문구로 바꾼다. 중단(`INTERRUPTED`)은 "배포나 재시작으로 끊김", 실패(`FAILED`)는 "기대와 다름", 오류(`ERROR`)는 "실행 오류" 로 구분해 보인다.
- 실패한 단계의 대화는 이미 있는 평가 대화 화면(`/admin/quality/conversations/{id}`)으로 연결한다.
- "더 보기" 쪽 넘기기는 이번에 넣지 않는다. 첫 쪽 20개로 배포 뒤 확인에 충분하다.

## 작업 항목

### 1. 웹 API 경로

- `web/src/app/api/admin/quality/scenarios/route.ts`: GET.
- `web/src/app/api/admin/quality/scenario-runs/route.ts`: GET(`cursor`), POST(`{scenario}` 형식 확인 뒤 상태 코드 그대로).
- `web/src/app/api/admin/quality/scenario-runs/[publicId]/route.ts`: GET. `PUBLIC_ID` 형식이 아니면 404.

### 2. `web/src/lib/quality-api.ts`

`ScenarioDefinition`, `ScenarioStep`, `ScenarioRun`, `ScenarioRunPage` 타입과 `fetchScenarios`, `fetchScenarioRuns`, `startScenarioRun`, 단계 상태와 까닭의 화면 문구 표를 더한다.

### 3. `web/src/components/admin/quality-scenarios.tsx`

시나리오 고르기와 "실행" 단추, 시작 결과 안내, 실행 목록. 실행 한 줄은 제목, 상태, 시작 시각, 중단 표시를 보이고 펼치면 단계 표(단계, 상태, 까닭, 기대, 관측, 대화 링크)를 보인다. 도는 실행이 있으면 15초마다 다시 읽는다.

### 4. `quality-checks.tsx`, `error-message.ts`

시나리오 절을 넣고, `QUALITY_SCENARIO_UNKNOWN`, `QUALITY_SCENARIO_RUN_NOT_FOUND` 문구를 더한다.

### 5. 문서

`docs/features/admin/scenario-checks/README.md` 의 지금 동작에 화면 절을 더한다. `docs/features/admin/agent-quality/design.md` 의 API 표 위에 시나리오 API 가 시나리오 README 에 있다고 한 줄 가리킨다.

### 6. `web/test/browser/admin-quality.spec.ts`

경로를 가로채 본다. 다시 읽기를 보는 사례는 기존 사례처럼 `page.clock.install()` 과 `runFor` 로 시간을 옮기고 고정 대기를 쓰지 않는다(rule-60). 시나리오를 골라 실행하면 `POST /api/admin/quality/scenario-runs` 에 그 id 만 가고 안내가 보인다. 409 `QUALITY_RUN_BUSY` 면 진행 중 안내가 보인다. 실패한 실행을 펼치면 실패 단계의 기대와 관측이 보이고, 중단된 실행은 중단 표시가 보이며 통과로 보이지 않는다.

카드 선택이 웹과 같은 서버 동작인지는 이미 있는 `web/test/browser/room-follow-ups.spec.ts`(웹의 "받아들이기" 가 `/accept` 를 부른다)와 phase 02 의 `ScenarioRunnerTest`(시나리오의 `accept` 가 같은 `FollowUpService.accept` 를 부른다)가 함께 지킨다.

## 검증

```bash
cd web && npx tsc --noEmit
cd web && npx eslint src/components/admin/quality-scenarios.tsx src/components/admin/quality-checks.tsx src/lib/quality-api.ts src/components/error-message.ts src/app/api/admin/quality/scenarios/route.ts src/app/api/admin/quality/scenario-runs/route.ts 'src/app/api/admin/quality/scenario-runs/[publicId]/route.ts'
cd web && npx playwright test --config test/browser/playwright.config.ts test/browser/admin-quality.spec.ts test/browser/room-follow-ups.spec.ts
cd backend && ./gradlew test --tests 'com.bifos.assistant.admin.quality.ScenarioApiTest'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `web/src/app/api/admin/quality/scenarios/route.ts` | 신규 |
| `web/src/app/api/admin/quality/scenario-runs/route.ts` | 신규 |
| `web/src/app/api/admin/quality/scenario-runs/[publicId]/route.ts` | 신규 |
| `web/src/lib/quality-api.ts` | 수정 |
| `web/src/components/admin/quality-scenarios.tsx` | 신규 |
| `web/src/components/admin/quality-checks.tsx` | 수정 |
| `web/src/components/error-message.ts` | 수정 |
| `web/test/browser/admin-quality.spec.ts` | 수정 |
| `docs/features/admin/scenario-checks/README.md` | 수정 |
| `docs/features/admin/agent-quality/design.md` | 수정 |
