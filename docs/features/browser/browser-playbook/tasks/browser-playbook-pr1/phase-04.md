# Phase 04. 읽은 비율 판정, 집계 API, 평가 기대값과 품질 묶음, 관리자 화면 연결, 문서 개정

**Execution profile**: standard

## 목표

화면 도구를 쓴 실행이 공통 요령을 먼저 읽었는지 판정하는 함수 하나를 두고, 평가 문항과 관리자 집계 API 가 함께 쓰게 한다. 관리자 공용 playbook 화면에 공통 항목과 겹침 까닭을 보이고 다른 기능의 문서를 개정한다.

**범위 외**: 품질 화면의 읽은 비율 카드(PR2).

## 컨텍스트

**요구사항**: REQ7

**근거 문서**: `docs/features/browser/browser-playbook/design.md` 의 "읽은 비율", "품질 묶음", "화면", "다른 기능의 규칙 변경"

- 판정 자리는 새 하위 기능 `backend/core/src/main/java/com/bifos/assistant/quality/browserguide/` 다. 구매 결과 집계(`quality.taskoutcome`, `admin.quality.application.TaskOutcomeReport`)의 주 나눔을 따른다.
- 평가 관측은 `quality.application.DeployCheckObserver.observe` 와 `EvalRunner.observe`, 판정은 `EvalJudge.judge`, 기대값은 `EvalBundle.EvalExpect` 다.
- 중계 도구의 실제 이름은 완료 사건의 `called_tool_name` 에만 있다(`ExecutionEvent.BRIDGE_TOOL`).

## 의도 메모

- 판정 결과를 저장하지 않는다. 조회할 때 센다(설계 DECISION7).
- 판정 불가 실행은 평가 실패로 세지 않고 `GUIDE_UNDECIDED` 를 남긴다.

## 작업 항목

### 1. 판정 함수와 집계

`BrowserGuideJudge`(순수 함수)와 주별 집계 서비스, `GET /api/v1/admin/quality/browser-guide`. `PlaybookChangeDates` 에 공통 파일 변경일 메서드.

### 2. 평가

`EvalExpect.browserGuideFirst`, 관측에 실행별 판정, `GUIDE_NOT_READ_FIRST` 와 `GUIDE_UNDECIDED`, 묶음 `browser-playbook.json`.

### 3. 화면과 문서

`web/packages/shared/src/lib/task-knowledge-cleanup.ts` 와 `playbook-api.ts`, 공용 playbook 목록에 공통 항목과 겹친 줄. 설계 "다른 기능의 규칙 변경" 표의 문서를 고친다.

### 4. 테스트

판정 함수 단위 테스트(같은 실행 앞뒤, 앞 turn 읽음, 맡은 에이전트, 탭 목록만, 중계 호출, 완료 없는 중계, 실제 이름 없는 중계의 앞뒤, 같은 호출 번호 여럿), 집계 API 테스트(주 나눔, 평가 사용자 제외, 변경일), `EvalBundlesTest`, `EvalJudge` 테스트, `admin-task-knowledge.spec.ts`.

## 검증

```bash
cd backend && orch slot heavy -- ./gradlew :core:test --tests '*BrowserGuide*' --tests '*EvalBundlesTest' --tests '*EvalJudge*' :app:test --tests '*BrowserGuide*'
orch slot heavy -- pnpm --dir web test:browser admin-task-knowledge.spec.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/core/src/main/java/com/bifos/assistant/quality/browserguide/` | 신규 |
| `backend/admin/src/main/java/com/bifos/assistant/admin/quality/presentation/QualityAdminController.java` | 수정 |
| `backend/core/src/main/resources/quality/bundles/browser-playbook.json` | 신규 |
| `web/packages/shared/src/lib/task-knowledge-cleanup.ts` | 수정 |
| `web/packages/admin/src/lib/playbook-api.ts` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/quality/browserguide/BrowserGuideJudgeTest.java` | 신규 |
| `backend/core/src/test/java/com/bifos/assistant/quality/application/EvalBundlesTest.java` | 수정 |
| `web/test/browser/admin-task-knowledge.spec.ts` | 수정 |
