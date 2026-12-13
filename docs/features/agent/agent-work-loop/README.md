# 비서의 작업 상태 관리

상태: 일부 구현

covers: `docs/features/agent/agent-work-loop/spec.md`, `docs/features/agent/agent-work-loop/design.md`

비서가 열린 로그인과 승인 카드, 멈춘 맡긴 일, 브라우저 차례를 살펴본다. 새 요청과 겹치는 일을 이어 가거나 정리하고, 사용자가 결정할 때는 먼저 묻는다.

동작과 인수 조건은 [스펙](spec.md)이, 서버와 화면의 책임 및 구현 순서는 [설계](design.md)가 갖는다.

서버의 새 전이는 기본으로 켜져 있다. `assistant.work-loop.enabled=false`로 끄더라도 저장된 선택과 만료 결과는 계속 읽는다.

대화에서는 사이트를 바꾸면 그만둘 일을 먼저 보여 준다. 접수한 선택에는 체크와 “선택했어요”를 남기고, 응답이 끊기면 서버에서 다시 읽어 아직 열린 카드만 고를 수 있게 한다. 로그인 시간이 지나면 카드에 다시 요청할 방법을 안내한다. 맡긴 일의 “확인 필요”는 작업 보드의 “대기”에 해당한다. 브라우저 차례를 기다리거나 승인한 일을 실행 중이면 양쪽 모두 “진행 중”이다.

대화에서 `GET /api/v1/chat/conversations/{conversationId}/login/site-changes`로 선택 카드를 읽고 같은 경로 뒤에 카드 번호를 붙여 POST로 답한다. 기존 넘기기 조회에 `includeClosedLogins=true`를 주면 닫힌 원인도 받는다.
