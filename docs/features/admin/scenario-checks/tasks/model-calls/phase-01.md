# Phase 01. 완료한 모델 호출을 모아 품질 화면에 표시한다

**Execution profile**: standard

## 목표

시나리오와 묶음 평가가 실제로 받은 공급자 응답 수와 집계 상태를 보여 준다.

**범위 외**: 배포 뒤 자동 확인과 일반 대화의 집계, 요금 계산, 예약 실행.

## 컨텍스트

고정 Hermes의 `post_api_request`는 성공한 공급자 응답마다 불리고 `on_session_end`는 턴이 끝날 때 불린다. 품질 실행만 표시한 session으로 시작하고 기존 profile 인증과 실행 기록으로 수집 자격을 확인한다.

**요구사항**: REQ9

**근거 문서**: `docs/features/admin/scenario-checks/spec.md`, `docs/features/admin/scenario-checks/design.md`

## 의도 메모

- 호출과 종료만 받아 어떤 요청을 빠뜨렸는지 확인한다. 호출 본문과 응답은 보관하지 않는다.
- 집계 전 기록과 집계 도중 끊긴 기록을 구분하고 실제 호출이 없는 화면의 0회와도 구분한다.

## 작업 항목

### 1. Hermes와 집계 경로를 연결한다

1. 고정 Hermes 소스에서 루트와 자식의 호출과 종료 시점을 확인하고 계약 테스트로 고정한다.
2. 평가가 연 대화와 따로 보낸 판정의 session을 표시한다. 자식과 후속 실행도 집계에 포함한다.
3. fos-ctx가 공급자 응답의 순번과 턴 종료의 총수를 보낸다. 기존 profile 인증을 적용하고 Control Plane은 등록된 평가 실행의 사건만 저장한다.
4. 종료 때 받은 순번과 총수를 비교하고 품질 화면에 집계 수와 상태를 표시한다.
### 2. 실제 HTTP와 화면의 결과를 검증한다

`backend/src/test/java/com/bifos/assistant/quality/application/QualityModelCallsApiTest.java`에서 가짜 Hermes로 정상 집계, 중복, 유실을 확인한다.
`web/test/browser/admin-quality-scenarios.spec.ts` 및 `web/test/browser/admin-quality.spec.ts`로 데스크톱과 모바일의 표시를 검증한다.

## 검증

```bash
python3 -m unittest discover -s hermes/tests -p 'test_fos_ctx_model_calls.py'
cd backend && ./gradlew test --tests '*QualityModelCallsApiTest' --tests '*ScenarioRunnerTest' --tests '*EvalRunnerTest'
pnpm --dir web test:browser admin-quality.spec.ts admin-quality-scenarios.spec.ts
node scripts/dev/check-local.ts --fast
```

## 변경 파일

| 파일 | 변경 |
| --- | --- |
| `backend/src/main/java/com/bifos/assistant/chat/conversation/domain/RunSession.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/mcp/presentation/AgentTokenAuthenticationFilter.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/orchestration/application/AgentRunner.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/quality/application/EvalPrimaryName.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/quality/application/EvalRunner.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/quality/application/EvalRuns.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/quality/application/QualityRunSlot.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/quality/application/QuestionConversations.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/quality/application/ScenarioRunner.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/quality/application/dto/EvalView.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/quality/application/dto/ScenarioRunView.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/quality/domain/QualityRun.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/shared/auth/ControlPlaneJwtFilter.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/shared/config/SecurityConfig.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/admin/quality/ScenarioApiTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/quality/application/EvalCleanerTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/quality/application/EvalRunnerTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/quality/application/ScenarioRunnerTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/quality/domain/QualityRunTest.java` | 수정 |
| `docs/features/admin/scenario-checks/README.md` | 수정 |
| `docs/features/admin/scenario-checks/design.md` | 수정 |
| `hermes/docs/contract/extension-points.md` | 수정 |
| `hermes/plugins/fos-ctx/README.md` | 수정 |
| `hermes/plugins/fos-ctx/__init__.py` | 수정 |
| `hermes/plugins/fos-ctx/plugin.yaml` | 수정 |
| `hermes/tests/test_fos_ctx.py` | 수정 |
| `hermes/tests/test_hermes_runs_stream_contract.py` | 수정 |
| `web/packages/admin/src/components/admin/quality-eval-row.tsx` | 수정 |
| `web/packages/admin/src/components/admin/quality/quality-scenario-row.tsx` | 수정 |
| `web/packages/admin/src/lib/quality-api.ts` | 수정 |
| `web/test/browser/admin-quality-scenarios.spec.ts` | 수정 |
| `web/test/browser/admin-quality.spec.ts` | 수정 |
| `test/e2e/fake-hermes/mcp.ts` | 수정 |
| `test/e2e/fake-hermes/run-routes.ts` | 수정 |
| `backend/src/main/java/com/bifos/assistant/quality/domain/QualityModelCall.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/quality/application/dto/ModelCallCoverage.java` | 신규 |
| `backend/src/test/resources/purge/tables.tsv` | 수정 |
| `backend/src/test/resources/purge/fixture.sql` | 수정 |
| `backend/src/main/java/com/bifos/assistant/quality/application/QualityModelCalls.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/quality/application/dto/ModelCallNotice.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/quality/infra/QualityModelCallStore.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/quality/presentation/QualityModelCallController.java` | 신규 |
| `backend/src/main/resources/db/migration/V20261204150028__scenario_model_calls.sql` | 신규 |
| `backend/src/test/java/com/bifos/assistant/quality/application/QualityModelCallsApiTest.java` | 신규 |
| `hermes/plugins/fos-ctx/model_calls.py` | 신규 |
| `hermes/tests/test_fos_ctx_model_calls.py` | 신규 |

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ9 | 고정 Hermes 소스 | 호출 시점과 자식의 공통 실행 경로를 계약 테스트로 확인 | 한 턴의 여러 응답을 관측하고 종료 수를 대조한다 | 로컬 소스와 테스트 대역 | worker | 없음 | PR 전 |
| REQ9 | 평가 전용 가짜 실행 | 루트, 자식, 후속, 의미 판정을 실행하고 같은 호출을 다시 보낸다 | 수신한 응답을 합하며 재전송을 한 번 센다 | 격리된 API와 DB | worker | 없음 | PR 전 |
| REQ9 | 유실된 호출과 모델 없는 화면 | 종료 수보다 적은 호출을 보내고 화면 검증은 모델 실행 없이 끝낸다 | 확인된 수와 집계 미완료를 표시하며 화면 검증은 0회로 표시한다 | 격리된 API와 DB, 브라우저 | worker | 없음 | PR 전 |
| REQ9 | 배포한 평가 기능 | 평가 전용으로 시나리오를 실행하고 품질 상세 수를 확인한다 | 공급자 호출 수와 집계 상태를 볼 수 있다 | 배포 환경 | 코디네이터 | 배포 뒤 | PR 뒤 |
