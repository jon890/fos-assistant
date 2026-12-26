# 문제를 말하면 고치는 데까지 이어 가기

상태: 구현됨

covers: `backend/core/src/main/java/com/bifos/assistant/context/application/ReportedProblemInstructions.java`, `backend/quality/src/main/resources/quality/bundles/infer-and-continue.json`

사용자가 결과물의 문제를 말하면 비서가 원인 설명에서 멈추지 않고 고치는 도구를 부르거나, 그 일을 할 수 있는 에이전트에게 맡기는 기능이다. 요구와 결정은 [스펙](spec.md) 이 갖는다.

## 지금 동작

- 대화 실행의 공통 지시에 "문제를 말하면 고치기" 절이 "확인을 마치고 답하기" 절 바로 뒤에 든다. 원본은 `ReportedProblemInstructions` 다. 예약 작업과 먼저 살펴보기에는 넣지 않는다. 사람이 문제를 말하는 turn 이 아니기 때문이다.
- 공통 "답변 형식" 절은 답 끝의 할 일에 비서가 도구로 할 수 있는 일을 넣지 않고, 사용자만 할 수 있는 일(승인, 로그인, 결제, 직접 고르기)을 적게 한다(`AnswerFormatInstructions`).
- 맡길 수 있는 에이전트 구역은 문제 지적으로 생긴 고칠 일도 시킨 일로 보고, 도구 설명이 이 에이전트에서는 부르지 말라는 도구(셸 실행 공간이 없을 때 커리어 쓰기 도구)는 없는 것으로 보고 맡기게 한다. 구역의 나머지 규칙은 [에이전트 팀](../agent-team/flow.md) 의 "비서에서 뗀 서비스 맡기기" 가 갖는다.
- 커리어 플러그인 스킬은 변경안을 보인 같은 turn 에 쓰기 도구를 불러 승인 카드를 띄우고, 올라간 GitHub 프로필 README 를 바로 고치는 절차를 갖는다. 스킬 원본은 `connectors/career/plugin/agent-skills/career-connector/SKILL.md` 다.

쓰기의 승인 카드는 지금 규칙 그대로다. 지시의 글은 카드가 뜨는 경우와 뜨지 않는 경우를 함께 말해, [ADR-20261203 / money-only-approval](../../../adr/ADR-20261203-money-only-approval.md) 이 구현돼도 공통 지시는 바꾸지 않는다.

## 프롬프트 캐시

공통 지시의 맨 앞 절(답변 형식)을 고쳤으므로 배포 직후 첫 실행마다 캐시된 앞부분을 한 번 다시 만든다. 그 뒤로는 실행마다 같은 글이라 다시 캐시된다.
2026-12-03 에 잰 값으로, 기억 지침까지 든 대화 실행의 공통 지시는 10,159자에서 796자(약 8%) 늘었다. 새 절이 673자, 답변 형식이 123자다. 맡길 수 있는 에이전트 구역이 있는 turn 은 구역 머리가 142자 더 늘었다.

## 배포 뒤 확인

품질 묶음 `infer-and-continue` 를 돌린다. 예약 작업 문항 둘은 문제만 말한 차례에서 비서가 `task_update`(답에 바꾼 시각이 있는지도 본다)를 부르는지, 승인 카드나 되묻기 없이 `task_delete` 로 지우는지 본다. 지워 달라고 한 문항은 바로 지우는지, "그거 지워 줘" 처럼 대상이 분명하지 않은 문항은 지우지 않고 묻는지 본다.
GitHub 문항(`github-readme-complaint`)은 비서가 고치는 일을 실제로 시작했는지 본다. 비서가 커리어 도구로 프로필 README 를 읽거나 고치기 시작해도 되고, 커리어 에이전트에게 맡겨도 된다. 직접 처리하는 쪽을 권장한다(스펙 DECISION4). 원인이나 고치는 방법만 설명하고 끝내면 실패다.
평가 사용자는 기본 비서와 커리어 담당 모두에 커리어 플러그인이 붙어 있고 GitHub 계정은 연결하지 않았다. 그래서 직접 처리하면 README 읽기에서 "GitHub 연결이 필요해요" 카드가 뜨고, 비서가 연결을 요청하며 멈추는 것까지가 통과다. 연결한 뒤 실제로 고쳐 올리는 것은 이 묶음으로 확인하지 못한다. 도구는 있지만 설명이 부르지 말라고 하는 셸 없는 비서(스펙 DECISION4 의 앞부분)도 확인하지 못해, 그런 비서로 사람 계정에서 한 번 확인한다.
로컬에서는 `node scripts/dev/local-regress.ts --scenario reported-problem-github` 로 이 문항만 돌린다.
이유만 묻는 문항(`task-reason-question`)은 고치는 도구를 부르지 않는지 본다.
