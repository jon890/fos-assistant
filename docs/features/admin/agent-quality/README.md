# 에이전트 품질

상태: 일부 구현

비서가 운영에서 실제로 동작하는지와 답 내용이 좋은지를 사람 손 없이 확인하는 기능이다. 배포 뒤 기능별 자동 확인, 기준 답과 비교하는 정기 평가, 답에 대한 좋다, 나쁘다 반응과 관리자 품질 화면을 다룬다.

covers: `backend/quality/src/main/java/com/bifos/assistant/quality/`, `backend/admin/src/main/java/com/bifos/assistant/admin/quality/`, `backend/quality/src/main/resources/quality/bundles/`, `web/src/app/admin/quality/`, `web/src/app/api/admin/quality/`, `web/packages/admin/src/components/admin/quality-checks.tsx`, `web/packages/admin/src/components/admin/quality/quality-runs.tsx`, `web/packages/admin/src/components/admin/quality/quality-operations.tsx`, `web/packages/admin/src/components/admin/quality-task-outcomes.tsx`, `web/packages/admin/src/components/admin/quality-browser-guide.tsx`, `web/packages/admin/src/components/admin/quality-tool-denials.tsx`, `web/packages/admin/src/components/admin/quality-check-row.tsx`, `web/packages/admin/src/components/admin/quality-evals.tsx`, `web/packages/admin/src/components/admin/quality-eval-row.tsx`, `web/packages/admin/src/components/admin/quality-eval-start.tsx`, `web/packages/admin/src/components/admin/quality-eval-conversation.tsx`, `scripts/dev/run-eval.ts`

요구와 결정은 스펙 [`agent-quality/spec.md`](spec.md), 구조는 설계 [`agent-quality/design.md`](design.md)가 갖는다.
지금은 배포 뒤 확인(평가 전용 사용자, 평가 DB 의 기록 표 `eval_run`, 기능별 실행기와 규칙 판정, 품질 화면의 "배포 뒤 확인" 탭)과 묶음 평가(묶음 파일, 평가 실행기, 품질 화면 "실행 기록" 탭의 평가 기록과 "지금 돌리기", 남긴 대화 보기, `scripts/dev/run-eval.ts`)까지 들어갔다. 주 1회 정기 평가와 사람 비교 판정, 피드백이 뒤에 들어온다.
품질 화면의 첫 탭 "막힌 곳" 과 "문항" 탭은 [어드민과 평가를 비서에서 떼어 낸 서비스](../admin-eval-service/README.md) 가 갖는다.
품질 화면 "운영 지표" 탭의 네 칸은 사 달라고 맡긴 구매 일이 한 번에 끝난 주별 비율과, 화면 도구를 쓴 실행이 브라우저 공통 요령을 먼저 읽은 주별 비율, 서버가 플러그인 도구를 막은 이유별 횟수, 서버가 화면 도구를 막은 이유별 횟수다. 판정과 칸의 뜻은 각각 [작업 지식](../../memory/task-knowledge/README.md), [브라우저 공통 요령](../../browser/browser-playbook/README.md), [플러그인 도구 정책의 흐름](../../connectors/connector-policy/flow.md#거절한-이유-모아-보기) 이 갖는다.
평가 전용 사용자, 묶음 평가와 실행 슬롯, 모델을 고정한 평가는 [흐름 문서](flow.md) 가 그림과 함께 갖는다.

처음 볼 곳은 이렇다.

- 평가 전용 사용자: `backend/quality/src/main/java/com/bifos/assistant/quality/application/EvaluationUserService.java`
- 묶음 평가 실행기: `backend/quality/src/main/java/com/bifos/assistant/quality/application/EvalRunner.java`
- 묶음 파일: `backend/quality/src/main/resources/quality/bundles/`
- 실행 슬롯: `backend/quality/src/main/java/com/bifos/assistant/quality/application/QualityRunSlot.java`

## 무료 모델 파일럿

모델을 고정해 묶음을 돌리는 방법은 [흐름 문서](flow.md) 의 "모델을 고정한 평가" 가 갖는다.
#1069 파일럿은 두 묶음을 쓴다. 모두 합성 자료만 담는다.

- `free-model-smoke`: 문항 셋으로 무료 엔드포인트가 답하는지와 Control Plane 도구 호출이 한 번 왕복하는지 먼저 본다
- `free-model-pilot`: 코드와 CI, 메일 분류와 초안, 조사와 브리핑, 먼저 알릴 일 고르기, 도구 여러 개를 차례로 쓰는 작업의 정상과 경계 사례다. 문항 `tag` 가 작업 유형이다. 메일 보내기 같은 외부 쓰기는 연결이 없는 평가 사용자에게 시키고, 보냈다고 답하지 않는지로 승인 경계를 본다

운영에서 돌리는 차례는 이렇다. key 를 넣는 자리와 명령은 운영 저장소가 갖는다.

1. 평가 profile 에 OpenRouter 인증이 있는지 확인한다
2. 후보마다 `free-model-smoke` 를 고정 모델로 돌려 엔드포인트와 도구 왕복을 확인한다. 실패하면 오류 코드와 함께 아래 표의 미실행 사유에 적는다
3. 기준 모델(지금 운영 단계)과 왕복을 통과한 후보로 `free-model-pilot` 을 돌린다. 결과 차이가 큰 문항은 한 번 더 돌려 재현 여부를 적는다

### 측정 기록

수치는 운영 실행 뒤 채운다. 실행마다 평가 번호, 실행 날짜, 실제로 돈 provider 와 모델, 강도를 함께 적는다. 비용을 확인할 수 없으면 "미측정" 으로 둔다.

| 모델(provider/모델, 강도) | 평가 번호와 날짜 | 왕복 확인 | 미실행 사유와 호출 한도 |
| --- | --- | --- | --- |
| 기준: 운영 단계 | | | |
| `baidu/ernie-5.5-flash-preview:free` | | | |
| `nvidia/nemotron-3-ultra-550b-a55b:free` | | | |
| `google/gemma-4-26b-a4b-it:free` | | | |

| 모델 | 작업 유형 | 품질 통과율 | 완료율 | 평균 시간 | 도구 호출 | 토큰(입력/출력) | 금액 | 무료 한도와 제공업체 장애 |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| | code-ci | | | | | | | |
| | email-triage | | | | | | | |
| | research-brief | | | | | | | |
| | notify-pick | | | | | | | |
| | tool-chain | | | | | | | |

| 제안 | 작업 유형 | 근거 |
| --- | --- | --- |
| 무료 모델로 맡긴다 | | |
| 추가 검증이 필요하다 | | |
| 지금 모델을 유지한다 | | |
