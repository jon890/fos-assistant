# 예매나 구매가 바뀌면 딸린 기록을 맞추자고 먼저 제안하기

상태: 일부 구현

covers: `docs/features/proactive/linked-change/spec.md`, `docs/features/proactive/linked-change/design.md`, `backend/quality/src/main/resources/quality/bundles/linked-change.json`, `backend/quality/src/main/resources/quality/eval-linked-change.txt`, `test/repo/linked-change-mock.test.ts`

비서를 거친 예매나 구매가 취소되거나 바뀌면, 비서가 딸린 가계부 지출과 일정에서 안 맞는 것을 찾아 카드로 먼저 맞추자고 제안하는 기능이다. 사용자가 밖에서 직접 취소하거나 바꾼 뒤 대화에서 말해도 제안한다. 서버가 묶음 문서를 구분하고 지키며 결과 답에서 묶음을 쓰게 한다. 비서가 따를 지침과 품질 문항은 있다. 무엇을 어떻게 맞출지는 모델이 정한다. 줄인 지침은 모의 예매처, 장부, 달력으로 실제 모델에서 품질 문항을 3번씩 통과했다(2026-12-26). 실제 캘린더로는 아직 확인하지 않았다.

- 요구와 결정은 [스펙](spec.md)이 갖는다.
- 바꿀 모듈과 묶음의 저장 형식, 검증 문항, PR 나눔은 [설계](design.md)가 갖는다.
- 구매부터 기록을 맞추기까지의 여정은 [흐름 그림](../../../flows/linked-change.md)이 갖는다.
- 지침은 DB 의 `linked-records` 지시문(`InstructionCatalog.LINKED_RECORDS`)이 갖고, 품질 문항은 `linked-change` 묶음이 갖는다.
- [이어서 하던 행동 제안](../next-step-habit/README.md)이 끝난 구매 뒤의 가계부 등록을 권하고, 이 기능은 취소되거나 바뀐 뒤를 맡는다.
