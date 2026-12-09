# 브라우저 서비스

상태: 일부 구현

covers: `docs/features/browser/browser-service/spec.md`

"내 브라우저" 를 다루는 기본 동작(탭 관리, 화면 읽기, 조작, 화면 사진, 원격 화면, 로그인 칸 채우기)을 브라우저 컨테이너 안의 TypeScript 서비스가 맡고, 해도 되는지를 정하는 안전 경계는 Control Plane 이 맡게 하는 기능이다.
요구와 결정은 [스펙](spec.md) 이, 구조와 PR 나눔은 [설계](design.md) 가, 결정의 근거와 버린 대안은 [ADR-20261209 / browser-service](../../../adr/ADR-20261209-browser-service.md) 가 갖는다.
서비스의 계약(동작, 원인 code, 서명)과 지금 흐름은 [흐름](flow.md) 이 갖는다.

1단계를 구현했다. 이미지 안에 서비스(`browser-image/service/`)가 떠서 서명한 요청만 받고 `ready` 와 `startup.trim` 을 갖는다.
Control Plane 은 켜기 전에 컨테이너의 열쇠를 프로필 폴더에 쓰고, 켜기의 준비 확인과 켠 직후 탭 정리, 살아 있음 확인을 서비스에 서명한 요청으로 한다. 열쇠를 받지 못했거나 동작이 모자란 브라우저는 쓸 때 껐다 켠다.
탭 관리와 화면 읽기, 조작, 원격 화면은 아직 CDP 중계로 돈다. 남은 것은 설계 "PR 나눔" 의 3번(읽는 동작)부터다.

지금의 동작은 [사용자 브라우저 흐름](../user-browser/flow.md) 과 [에이전트의 내 브라우저 조작 흐름](../agent-browser/flow.md) 이 갖는다.
