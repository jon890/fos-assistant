# 비서의 작업 상태 관리

상태: 일부 구현

covers: `docs/features/agent/agent-work-loop/spec.md`, `docs/features/agent/agent-work-loop/design.md`

비서가 열린 로그인과 승인 카드, 멈춘 맡긴 일, 브라우저 차례를 살펴본다. 새 요청과 겹치는 일을 이어 가거나 정리하고, 사용자가 결정할 때는 먼저 묻는다.

동작과 인수 조건은 [스펙](spec.md)이, 서버와 화면의 책임 및 구현 순서는 [설계](design.md)가 갖는다.

서버의 새 전이는 `assistant.work-loop.enabled`가 켜졌을 때 시작한다. 기본값은 꺼짐이다. 화면에서 사이트 변경을 선택하고 닫힌 로그인과 하위 작업의 만료 원인을 표시할 수 있게 된 뒤 켠다. 끄더라도 저장된 선택과 만료 결과는 계속 읽는다.

대화에서 `GET /api/v1/chat/conversations/{conversationId}/login/site-changes`로 선택 카드를 읽고 같은 경로 뒤에 카드 번호를 붙여 POST로 답한다. 기존 넘기기 조회에 `includeClosedLogins=true`를 주면 닫힌 원인도 받는다.
