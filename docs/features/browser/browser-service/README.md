# 브라우저 서비스

상태: 설계까지

covers: `docs/features/browser/browser-service/spec.md`

"내 브라우저" 를 다루는 기본 동작(탭 관리, 화면 읽기, 조작, 화면 사진, 원격 화면, 로그인 칸 채우기)을 브라우저 컨테이너 안의 TypeScript 서비스가 맡고, 해도 되는지를 정하는 안전 경계는 Control Plane 이 맡게 하는 기능이다.
요구와 결정은 [스펙](spec.md) 이, 구조와 PR 나눔은 [설계](design.md) 가, 결정의 근거와 버린 대안은 [ADR-20261209 / browser-service](../../../adr/ADR-20261209-browser-service.md) 가 갖는다. 아직 구현하지 않았다.

지금의 동작은 [사용자 브라우저 흐름](../user-browser/flow.md) 과 [에이전트의 내 브라우저 조작 흐름](../agent-browser/flow.md) 이 갖는다.
