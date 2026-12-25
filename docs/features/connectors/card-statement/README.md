# 카드 이용 내역을 읽어 가계부에 넣기

상태: 일부 구현

covers: `docs/features/connectors/card-statement/spec.md`

일주일에 한 번 할 일로 알리고, 사용자가 누르면 카드사 로그인부터 시작해 새 거래를 가계부에 넣는 기능이다. 플러그인이 선언한 비밀 인자를 기록과 로그에서 가리는 부분(PR6), 할 일에 저장한 시작 글로 새 메시지를 보내는 서버(PR2)와 할 일의 "지금 하기" 단추(PR3), 금융 사이트의 로그인 값을 저장하지 않는 서버(PR1)만 구현했다. 카드에 저장 안내를 바꿔 보이는 화면(PR5)은 아직이다. 나머지는 아직이고, 나눔은 [설계](design.md)의 "PR 나눔" 이 갖는다.

- 요구와 결정, 조사한 카드사는 [스펙](spec.md), 지금과 바꿀 흐름의 그림은 [흐름](flow.md), 로그인 값 저장과 금지 화면의 경계, 가계부 도구를 부르는 순서, 가계부와 정한 것, PR 나눔과 확인할 칸은 [설계](design.md)가 갖는다.
- 로그인 카드는 [대화 안 로그인](../../browser/in-chat-login/README.md), 화면 조작은 [내 브라우저 조작](../../browser/agent-browser/README.md), 카드사마다의 화면 요령은 [작업 지식](../../memory/task-knowledge/README.md), 메일 읽기는 [Gmail 플러그인](../gmail-connector/README.md)이 갖는다.
- 구매 뒤 지출을 넣자는 제안은 [이어서 하던 행동 제안](../../proactive/next-step-habit/README.md), 취소한 구매의 지출을 맞추자는 제안은 [딸린 기록 맞추기](../../proactive/linked-change/spec.md)가 갖는다.
- 거래를 분류하고 저장하는 도구와 거래 번호는 가계부 저장소가 만든다.
