# 브라우저 화면 하나: 브라우저 하나에 화면 하나, 일 하나

상태: 설계까지

covers: `docs/features/browser/browser-single-screen/spec.md`

"내 브라우저" 에서 탭을 쓰지 않고, 브라우저 하나의 화면 하나를 비서의 일 하나가 쓰게 하는 기능이다. 비서의 도구는 탭 번호 없이 "지금 화면" 을 다루고, 사람도 같은 화면을 본다.
요구와 결정은 [스펙](spec.md) 이, 구현 구조와 PR 나눔은 [설계](design.md) 가 갖는다. 아직 구현하지 않았다.

지금의 동작은 [에이전트의 내 브라우저 조작 흐름](../agent-browser/flow.md) 과 [사용자 브라우저 흐름](../user-browser/flow.md) 이 갖는다. 브라우저를 누가 조작하는지는 [브라우저 잠금 스펙](../browser-lock/spec.md) 이, 조작을 누가 실행하는지는 [브라우저 서비스 스펙](../browser-service/spec.md) 이 갖는다.
