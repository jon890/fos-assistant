# 어드민과 평가를 비서에서 떼어 낸 서비스

상태: 일부 구현

평가가 어디서 막히는지, 어떤 모델이 답했는지, 시간과 토큰, 비용이 얼마나 들었는지를 화면에서 보고, 평가의 문항과 결과를 비서와 다른 DB 와 서버로 옮기는 기능이다. 마지막에는 어드민 화면과 평가가 비서와 따로 뜨는 한 서비스가 된다.

covers: `web/src/app/admin/quality/page.tsx`, `web/src/app/admin/quality/questions/page.tsx`, `web/src/app/admin/quality/runs/[id]/page.tsx`, `web/src/app/admin/quality/questions/[bundle]/[question]/page.tsx`, `web/packages/admin/src/components/admin/quality/quality-overview.tsx`, `web/packages/admin/src/components/admin/quality/quality-questions.tsx`, `web/packages/admin/src/components/admin/quality/quality-run-detail.tsx`, `web/packages/admin/src/components/admin/quality/quality-question-detail.tsx`, `web/packages/admin/src/components/admin/quality/eval-item-detail.tsx`, `web/packages/admin/src/components/admin/quality/running-eval.tsx`, `web/packages/admin/src/components/admin/quality/use-eval-read.ts`, `web/packages/admin/src/lib/eval-overview.ts`, `web/packages/admin/src/lib/eval-run.ts`, `web/packages/admin/src/components/admin/quality-checks.tsx`, `web/packages/admin/src/components/admin/quality-evals.tsx`, `web/packages/admin/src/lib/quality-api.ts`, `contracts/control-plane/admin/quality-check.yaml`, `contracts/control-plane/admin/quality-eval.yaml`, `contracts/control-plane/admin/quality-overview.yaml`, `contracts/control-plane/internal/eval-import.yaml`, `contracts/control-plane/admin/eval-definition.yaml`

1단계는 모두 들어갔다. 품질 화면의 탭과 막힌 곳, 도는 중인 평가, 실행 하나와 문항 하나의 화면을 쓴다. 2단계는 평가 결과를 비서 DB 와 나눈 평가 DB 에 저장하는 것까지 들어갔다. 평가 DB 에 닿지 못하면 평가 화면만 열리지 않고 비서는 그대로 돈다. 문항도 평가 DB 에서 읽는다. 저장소의 묶음 파일을 고친 PR 은 배포 때 새 버전으로 들어가고, 결과마다 돈 문항의 버전이 남는다. 로컬에서 돌린 결과를 받는 API 가 있고, 실행 기록과 실행 하나, 문항 하나의 화면이 로컬 결과를 "로컬" 로 표시한다. 막힌 곳의 합계는 기본으로 운영만 세고 "로컬도 함께" 를 고를 수 있다. 로컬 결과를 보내는 스크립트는 다음 PR 이 만든다. 문항과 묶음을 더하고, 고치고, 쉬게 하고, 되돌리고, 기다리는 PR 의 글을 고르는 API 가 있다. 그 화면은 설계만 있다. 3단계는 첫 부분만 들어갔다. 고정한 모델과 비울 것, 지울 때를 평가 대화에 적어 두어, 비서가 다시 떠도 잃지 않는다. 비서의 평가용 주소와 평가 서버는 설계만 있다. 평가를 돌리고 결과를 읽는 일은 [에이전트 품질](../agent-quality/README.md) 과 [시나리오 검증](../scenario-checks/README.md) 이 갖는다. 관리자 화면의 틀은 [관리자 영역](../admin-area/README.md) 이 갖는다.

네 단계로 나눠 만든다. 단계마다 혼자 머지해도 쓸모가 있다.

| 단계 | 끝나면 달라지는 것 |
| --- | --- |
| 1 새 평가 화면 | 계속 막히는 문항과 까닭, 모델, 시간, 비용을 지금 관리자 화면에서 본다 |
| 2 평가 DB 와 문항 이동 | 문항을 화면에서도 고치고 되돌린다. 이 맥에서 돌린 평가도 같은 화면에 모인다 |
| 3 평가용 주소와 평가 서버 | 평가 서버를 따로 배포한다. 평가 코드를 고쳐도 비서를 다시 띄우지 않는다 |
| 4 어드민 웹 이동 | 어드민 화면이 평가 서버와 함께 한 서비스로 뜬다. 비서 웹에는 관리자 코드가 없다 |

처음 볼 곳은 이렇다.

- 요구와 결정: [스펙](spec.md)
- 구조, 계약, PR 나눔, 첫 단계 구현 인계: [설계](design.md)
- 단계마다의 흐름 그림: [흐름](flow.md)
- 옛 결정을 바꾼 까닭: [ADR-20261226 / admin-eval-service](../../../adr/ADR-20261226-admin-eval-service.md)
