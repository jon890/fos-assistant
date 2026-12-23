# 비서가 이어서 하는 로그인

상태: 설계까지

covers: `docs/features/browser/assistant-login/spec.md`, `docs/features/browser/assistant-login/design.md`

로그인 화면도 대화하던 비서가 다른 화면과 같은 방법으로 읽고 다룬다. 서버는 비밀값을 칸에 넣는 일과 안전 경계, 시간과 횟수 상한만 맡는다.

요구와 결정은 [스펙](spec.md)이, 구조와 옮기는 순서는 [기술 설계](design.md)가 갖는다. 구현하기 전까지 지금 동작은 [로그인 정보 보관과 대화 안 로그인](../in-chat-login/README.md)이 갖는다.
