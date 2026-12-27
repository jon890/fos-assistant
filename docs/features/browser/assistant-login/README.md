# 비서가 이어서 하는 로그인

상태: 일부 구현

covers: `docs/features/browser/assistant-login/spec.md`, `docs/features/browser/assistant-login/design.md`, `browser/service/page/screen-parts.ts`, `browser/service/page/frames.ts`, `browser/service/page/photo-check.ts`, `backend/core/src/main/java/com/bifos/assistant/browser/application/service/BrowserDialogAnswers.java`, `backend/core/src/main/java/com/bifos/assistant/mcp/browser/application/service/McpBrowserDialogAnswers.java`

로그인 화면도 대화하던 비서가 다른 화면과 같은 방법으로 읽고 다룬다. 서버는 비밀값을 칸에 넣는 일과 안전 경계, 시간과 횟수 상한만 맡는다.

요구와 결정은 [스펙](spec.md)이, 구조와 옮기는 순서는 [기술 설계](design.md)가 갖는다. 
옛 로그인 코드를 지우기 전까지 동작을 그대로 두고 나누는 구조와 순서는 기술 설계의 [지우기 전까지 로그인 코드를 나누는 설계](design.md#지우기-전까지-로그인-코드를-나누는-설계)가 갖는다.
들어온 것은 설계의 PR 1 이다. 비서와 로그인 판단이 같은 판정으로 화면을 읽고, 요소가 지금 눌리는지와 까닭을 알리고, 같은 등록 도메인의 끼워진 화면을 함께 읽고, 비밀값이 글자로 드러난 때만 화면 사진을 막는다. 확인 창에 답하는 PR 3a 와 3b 도 들어와, 시킨 일을 하다 뜬 사이트의 확인 창에는 비서가 답한다. 구매와 이어진 창, 시킨 일이어도 결제, 송금, 삭제, 해지를 묻는 창, 시킨 일과 다른 조건이 붙은 창은 사용자에게 넘긴다. 나머지가 들어오기 전까지 로그인을 이어 가는 지금 동작은 [로그인 정보 보관과 대화 안 로그인](../in-chat-login/README.md)이 갖는다.
