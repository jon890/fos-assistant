## ADR-20261111 / connector-handoff: 플러그인이 사람 손이 필요한 화면을 만나면 오류가 아닌 결과로 돌려주고, Hermes 의 hook 이 Control Plane 에 알린다

**카드의 종류와 알림은 모델이 쓴 글이 아니라 플러그인 결과의 `handoff` 칸에서만 나온다. 실행은 사람을 기다리지 않고 끝난다.**

## 왜

플러그인이 로그인이나 보안문자 화면에서 멈추면 사람이 풀어야 한다. 그런데 플러그인의 결과는 모델에게 바로 가서 Control Plane 이 보지 못하고, 카드를 띄울 수도 없다.

처음에는 오류로 돌려줬다. Hermes 는 같은 MCP 서버의 오류가 이어서 3번 나면 잠시 그 서버를 부르지 않는다.
그래서 사람이 보안문자를 풀어도 다음 호출이 사이트에 닿지 못했다.

## 정한 것

- **결과의 모양**: 오류 표시(`isError`) 없이 `status` 를 `HUMAN_ACTION_REQUIRED` 로 두고 `handoff` 에 종류를 싣는다. `message` 가 모델에게 일이 끝나지 않았다고 알린다.
- **알리는 길**: fos-ctx 의 `transform_tool_result` hook 이 그 칸을 서명해 보낸다. Control Plane 은 같은 호출의 판정 줄을 찾아 한 번만 적고 알림을 낸다.
- **종류의 원본**: `HandoffNeed` 가 갖는다. 결제처럼 서버만 적는 종류는 플러그인이 내도 받지 않는다.
- **로그인**: hook 이 잠깐 기다리고, 그 사이 Control Plane 이 저장한 로그인으로 다시 로그인하면 카드 없이 잇는다. 못 하면 카드로 간다.
- **연결 값이 빈 플러그인**: `connection` 종류로 낸다. 브라우저 화면 없이 연결 카드가 뜬다.
- **화면 없는 넘기기**: 사람이 이미 브라우저를 쓰고 있어 화면을 만들지 못했거나 연결 값이 비었을 때만 `tab` 없이 보낸다. 서명할 글의 그 자리는 빈 글로 둔다.
- **보이는 화면**: 카드는 그 브라우저의 지금 화면을 연다.
- **닫기**: 카드의 단추나 같은 플러그인의 다음 호출이 닫는다. 연결 카드는 같은 도구가 성공해야 닫히고, 사람이 보낸 다른 메시지는 닫지 않는다.

카드의 상태와 이어 가기는 [휴대폰 기본 대화 설계](../../../docs/features/chat/mobile-default-chat/design.md) 의 "넘기기의 상태" 가, 결제 넘기기는 [결제 넘기기 설계](../../../docs/features/connectors/payment-handoff/design.md) 가 갖는다.

## 고르지 않은 방법

- **모델이 답 끝에 태그를 단다**: 태그를 빠뜨리거나 바꾸면 카드가 뜨지 않거나 틀린다.
- **플러그인이 Control Plane 에 직접 알린다**: 플러그인이 운영 주소와 인증을 가져야 한다.
- **Hermes 의 도구 완료 사건을 읽는다**: 결과가 잘리고 호출 번호가 없어 판정 줄과 맞출 수 없다.
- **`assistant.json` 에 넘기기 종류를 선언한다**: 검증과 전달을 늘려야 하는데, 결과를 만드는 것은 소스라 막아 주는 것이 적다.
- **새 표를 만든다**: 판정 줄이 이미 사용자, 대화, 실행, 플러그인을 갖는다.
- **실행을 멈추고 사람을 기다린다**: 기다리는 동안 동시 실행 자리를 잡는다.

## 감수하는 점

- hook 이 알리지 못하면 카드가 없고 모델의 글 안내만 남는다.
- 오류로 세지 않으므로 모델이 안내를 어기고 같은 화면을 되풀이해 불러도 멈추게 하는 장치가 없다.
- 결과의 모양을 바꿀 때는 fos-ctx 를 플러그인보다 먼저 배포해야 한다.

---

- **Date**: 2026-11-11
- **status**: `accepted`
- **정한 사람**: 사용자(2026-11-10 확인)와 작성자
- **관련 코드**: [`handoff.py`](../../../hermes/plugins/fos-ctx/handoff.py), [`HandoffNeed`](../../../backend/core/src/main/java/com/bifos/assistant/connector/action/domain/type/HandoffNeed.java), [`ConnectorHandoffs`](../../../backend/core/src/main/java/com/bifos/assistant/connector/handoff/application/ConnectorHandoffs.java)
- **관련 문서**: [사용자 브라우저 흐름](../../../docs/features/browser/user-browser/flow.md) 의 "대화 위 화면"
