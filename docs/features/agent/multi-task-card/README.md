# 일 하나를 하위 작업으로 나눠 맡기는 큰 작업 카드

상태: 구현됨

covers: `docs/features/agent/multi-task-card/spec.md`, `docs/features/agent/multi-task-card/design.md`

비서가 일 하나를 하위 작업으로 나눠 동시에 맡기고, 대화 흐름의 큰 작업 카드 하나에서 하위 작업의 진행을 보이다가 모두 끝나면 합친 결과 답 하나로 마무리하는 기능이다.
비서는 하위 작업마다 일에 맞는 모델 단계를 고를 수 있고, 고르지 않으면 비서와 같은 단계로 돈다.
맡기기, 차례, 멈춤과 이어 가기, 결과 답, 카드 화면의 실제 흐름은 [흐름 문서](flow.md) 가 그림과 함께 갖는다. 요구와 결정은 [스펙](spec.md), 구조와 PR 나눔은 [설계](design.md) 가 갖는다.

지금은 비서가 일을 나눠 맡기는 길과 서버 동작, 맡은 에이전트의 결과 보고 서버, 조작 목적과 줄 읽기 API(PR2-1b), 큰 작업 카드 화면(PR2-2), 브라우저 차례(PR3), 비서의 먼저 로그인(PR4), 보고로 그리는 결과 보기(PR2-3)가 켜졌다. 쇼핑 구매 PR6, PR7 로 플러그인 고르기 카드 기다림과 시간 지남, 단계 보기와 줄 안의 고르기 카드가 켜졌다.

처음 볼 곳은 이렇다.

- 맡기는 도구와 일 저장: `backend/core/src/main/java/com/bifos/assistant/mcp/tool/delegate/`, `backend/core/src/main/java/com/bifos/assistant/orchestration/work/application/WorkDelegations.java`
- 맡기며 고른 모델 단계: `backend/core/src/main/java/com/bifos/assistant/chat/modelchoice/application/DelegatedModelTiers.java`
- 차례와 실행, 마무리: `backend/core/src/main/java/com/bifos/assistant/orchestration/subtask/application/SubtaskScheduler.java`, `backend/core/src/main/java/com/bifos/assistant/orchestration/subtask/application/SubtaskRunner.java`, `backend/core/src/main/java/com/bifos/assistant/orchestration/subtask/application/SubtaskAttempts.java`, `backend/core/src/main/java/com/bifos/assistant/orchestration/subtask/application/Subtasks.java`, `backend/core/src/main/java/com/bifos/assistant/orchestration/work/application/WorkFinisher.java`
- 카드 화면: `web/src/components/chat/work-card.tsx`, 문구와 셈은 `web/src/lib/work-card.ts`
- 여러 기능을 거치는 여정은 [맡긴 일이 끝나기까지](../../../flows/delegated-work.md) 가 한 장으로 보인다.
