# 끝났다고 말하기 전에 확인하기

상태: 일부 구현

covers: `backend/core/src/main/resources/db/instructions/changes/verify-before-answer/2.md`, `backend/core/src/main/resources/db/instructions/changes/verify-before-answer/3.md`, `backend/core/src/main/resources/db/instructions/changes/tool-agent-report/2.md`, `backend/core/src/main/resources/db/instructions/changes/approval-card/2.md`, `browser/service/synthetic/synthetic-writes.ts`, `backend/quality/src/main/java/com/bifos/assistant/quality/expect/domain/SyntheticWrite.java`, `backend/quality/src/main/resources/quality/bundles/verify-before-done.json`

비서가 사이트 화면에서 한 신청, 등록, 게시, 저장이 정말 됐는지 결과를 읽어 본 뒤에 끝났다고 말하게 하는 기능이다. 요구와 결정은 [스펙](spec.md), 지금 흐름과 바꿀 흐름은 [흐름](flow.md), 지침과 평가의 자리는 [설계](design.md) 가 갖는다.

- 만든 것: "확인을 마치고 답하기" 지시문의 쓰기 확인 문단, 이미 제출했고 확인만 못 한 맡긴 일을 다시 돌지 않게 보고시키는 안내, 맡은 에이전트가 확인 여부와 본 근거를 `agent_report` 로 보고하는 것, 확인하지 못한 제출과 오류로 끝난 실행이 두 번 제출하지 않게 하는 것, 확인하려는 화면의 로그인이 풀렸을 때 저장한 로그인으로 카드 없이 다시 들어가 보는 것, 여섯 문항(묶음 `verify-before-done`). 대화의 비서와 맡은 에이전트가 같은 지시문을 받는다.
- 아직 만들지 않은 것: 확인했다고 보고한 화면을 실제로 열었는지 서버가 실행 기록과 견주는 것.
- 여섯 문항은 실제 모델로 아직 돌리지 않았다.
