# 비서가 이어서 하는 로그인

상태: 일부 구현

covers: `docs/features/browser/assistant-login/spec.md`, `docs/features/browser/assistant-login/design.md`, `browser/service/page/screen-parts.ts`, `browser/service/page/frames.ts`, `browser/service/page/photo-check.ts`, `backend/core/src/main/java/com/bifos/assistant/browser/application/service/BrowserDialogAnswers.java`, `backend/core/src/main/java/com/bifos/assistant/mcp/browser/application/service/McpBrowserDialogAnswers.java`

로그인 화면도 대화하던 비서가 다른 화면과 같은 방법으로 읽고 다룬다. 서버는 비밀값을 칸에 넣는 일과 안전 경계, 시간과 횟수 상한만 맡는다.

저장한 비밀번호로 간편 로그인을 이어 가다 전체 대기 상한에 이르면 이미 받은 판단을 쓴다. 답이 없거나 화면이 넘어가는 중이면 현재 화면을 한 번 더 판단한다. 원래 사이트로 처음 돌아온 화면에서 완료 답을 받았을 때도 복귀 화면으로 한 번 더 확인한다. 원래 사이트의 로그인이 끝났으면 카드를 띄우지 않고 하던 일을 이어 간다. 완료를 확인하지 못하면 판단에 맞는 단계로 이어 간다. 상한 뒤에는 화면만 확인한다.

다시 로그인과 로그인 카드에서는 모델이 지원할 때 중간 추론 강도보다 높은 설정을 중간으로 낮춘다.

요구와 결정은 [스펙](spec.md)이, 구조와 옮기는 순서는 [기술 설계](design.md)가 갖는다. 
옛 로그인 코드를 지우기 전까지 동작을 그대로 두고 나누는 구조와 순서는 기술 설계의 [지우기 전까지 로그인 코드를 나누는 설계](design.md#지우기-전까지-로그인-코드를-나누는-설계)가 갖는다.
들어온 것은 설계의 PR 1 이다. 비서와 로그인 판단이 같은 판정으로 화면을 읽고, 요소가 지금 눌리는지와 까닭을 알리고, 같은 등록 도메인의 끼워진 화면을 함께 읽고, 비밀값이 글자로 드러난 때만 화면 사진을 막는다. 확인 창에 답하는 PR 3a 와 3b 도 들어와, 시킨 일을 하다 뜬 사이트의 확인 창에는 비서가 답한다. 구매와 이어진 창, 시킨 일이어도 결제, 송금, 삭제, 해지를 묻는 창, 시킨 일과 다른 조건이 붙은 창은 사용자에게 넘긴다. 대화와 아침 브리핑에서는 비서가 작업 화면의 칸을 골라 저장한 로그인 값을 넣게 하고, 끝내지 못하면 대화에서는 지금 로그인 카드를 띄우고 브리핑에서는 그 서비스를 로그인 필요로 남긴다. 나머지가 들어오기 전까지 로그인을 이어 가는 지금 동작은 [로그인 정보 보관과 대화 안 로그인](../in-chat-login/README.md)이 갖는다.
