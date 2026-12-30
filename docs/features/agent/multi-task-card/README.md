# 일 하나를 하위 작업으로 나눠 맡기는 큰 작업 카드

상태: 구현됨

covers: `docs/features/agent/multi-task-card/spec.md`, `docs/features/agent/multi-task-card/design.md`, `backend/core/src/main/resources/db/instructions/changes/work-result/`, `backend/core/src/main/resources/db/instructions/changes/delegate-result/`, `backend/core/src/main/resources/db/instructions/changes/subtask-input/`

비서가 일 하나를 하위 작업으로 나눠 동시에 맡기고, 대화 흐름의 큰 작업 카드 하나에서 하위 작업의 진행을 보이다가 모두 끝나면 합친 결과 답 하나로 마무리하는 기능이다.
비서는 하위 작업마다 일에 맞는 모델 단계를 고를 수 있고, 고르지 않으면 비서와 같은 단계로 돈다.
맡기기, 차례, 멈춤과 이어 가기, 결과 답, 카드 화면의 실제 흐름은 [흐름 문서](flow.md) 가 그림과 함께 갖는다. 요구와 결정은 [스펙](spec.md), 구조와 PR 나눔은 [설계](design.md) 가 갖는다.

지금은 비서가 일을 나눠 맡기는 길과 서버 동작, 맡은 에이전트의 결과 보고 서버, 조작 목적과 줄 읽기 API(PR2-1b), 큰 작업 카드 화면(PR2-2), 브라우저 차례(PR3), 비서의 먼저 로그인(PR4), 보고로 그리는 결과 보기(PR2-3)가 켜졌다. 쇼핑 구매 PR6, PR7 로 플러그인 고르기 카드 기다림과 시간 지남, 단계 보기와 줄 안의 고르기 카드가 켜졌다.

## 정한 규칙

기다리고 다음 turn 을 여는 구조는 [ADR-040](../../../../backend/docs/adr/ADR-040-위임-결과는-control-plane-이-부모-대화의-다음-turn-을-열어-전한다.md) 이 갖는다.

- **일 하나에 결과 답 하나**: 하위 작업이 모두 끝나면 결과를 합친 답 하나를 쓴다. 하위 작업마다 답이 오면 내용이 겹치고, 합쳐야 끝나는 일을 끝내지 못한다. (사용자 결정 2026-12-04)
- **도착을 따로 알리지 않는다**: 「결과가 도착했어요」 같은 알림 줄 없이 결과 답이 바로 보인다. 끝난 것이 분명해 다시 알릴 필요가 없다. (2026-12-04)
- **모두 실패해도 결과 답을 쓴다**: 비서가 못 한 까닭을 받아 다른 방법을 쓰거나, 무엇을 왜 못 했는지 말한다. (2026-12-21)
- **그만둔 일에는 결과 답이 없다**: 그만두기는 일을 접겠다는 뜻이다. 끝난 하위 작업의 결과는 카드에 남는다. (2026-12-04)

## 처음 볼 곳


- 맡기는 도구와 일 저장: `backend/core/src/main/java/com/bifos/assistant/mcp/tool/delegate/`, `backend/core/src/main/java/com/bifos/assistant/orchestration/work/application/WorkDelegations.java`
- 맡기며 고른 모델 단계: `backend/core/src/main/java/com/bifos/assistant/chat/modelchoice/application/DelegatedModelTiers.java`
- 차례와 실행, 마무리: `backend/core/src/main/java/com/bifos/assistant/orchestration/subtask/application/SubtaskScheduler.java`, `backend/core/src/main/java/com/bifos/assistant/orchestration/subtask/application/SubtaskRunner.java`, `backend/core/src/main/java/com/bifos/assistant/orchestration/subtask/application/SubtaskAttempts.java`, `backend/core/src/main/java/com/bifos/assistant/orchestration/subtask/application/Subtasks.java`, `backend/core/src/main/java/com/bifos/assistant/orchestration/work/application/WorkFinisher.java`
- 카드 화면: `web/src/components/chat/work-card.tsx`, 문구와 셈은 `web/src/lib/work-card.ts`
- 여러 기능을 거치는 여정은 [맡긴 일이 끝나기까지](../../../flows/delegated-work.md) 가 한 장으로 보인다.
