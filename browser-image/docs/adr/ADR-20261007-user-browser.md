## ADR-20261007 / user-browser: 사용자마다 브라우저 하나를 Control Plane 이 띄우고, 로그인은 그 사용자의 프로필 폴더에만 남긴다

**브라우저는 사용자마다 컨테이너 하나다. 만들고 멈추고 지우는 일은 Control Plane 만 하고, 로그인 상태는 데이터베이스에 넣지 않는다.**

## 왜

처음에는 운영자가 사용자마다 Chrome 을 손으로 띄우고, 사람이 개발자 도구로 들어가 로그인했다. 사용자가 늘면 감당할 수 없었다.

셸 실행 공간의 컨테이너 규칙을 함께 쓰는 길도 있었다. 그러나 브라우저에 필요한 망과 실행 조건을 더하면 셸을 묶던 제약이 함께 풀린다.

## 정한 것

- **단위**: 사용자 하나에 브라우저 하나다. 여러 사용자가 한 브라우저를 함께 쓰지 않는다.
- **수명**: 켤 때마다 컨테이너를 새로 만들고 멈출 때 지운다. 남는 것은 프로필 폴더뿐이라 이미지를 바꾸면 다음에 켤 때부터 새 이미지가 뜬다.
- **만드는 쪽**: Control Plane 이 브라우저 전용 Docker socket proxy 를 거쳐 만든다. proxy 는 생성 요청의 본문을 검사하며, 셸용 proxy 와 정책을 나눈다.
- **망**: 브라우저는 인터넷에 나갈 수 있고, 브라우저에 닿는 것은 Control Plane 하나다. Hermes 와 플러그인, 셸 실행 공간은 브라우저 주소를 받지 않는다.
- **상태**: Control Plane 이 `user_browser` 표에 상태를 갖고, 기동할 때와 주기 점검에서 실제 컨테이너와 맞춘다. 상태마다의 뜻은 [흐름 문서](../../../docs/features/browser/user-browser/flow.md) 가 갖는다.
- **사람이 보는 화면**: 웹은 그림을 SSE 로 받고 입력을 POST 로 보낸다. 웹이 보낼 수 있는 것은 정한 입력뿐이고 브라우저의 디버깅 명령(CDP)은 보내지 못한다.
- **사람의 입력**: 화면 그림과 입력 내용은 저장하지 않고 로그에도 남기지 않는다.

자동으로 멈추는 시간, 동시에 켜 둘 수, 지우기, 관리자가 할 수 있는 일은 [사용자 브라우저 기능](../../../docs/features/browser/user-browser/README.md#정한-규칙) 이 갖는다.

## 고르지 않은 방법

- **셸 실행 공간의 proxy 에 브라우저를 더한다**: 이미지, 망, 컨테이너 수의 규칙이 셸과 섞인다.
- **Hermes 가 컨테이너를 만든다**: Hermes 쪽 자식 프로세스가 뚫리면 브라우저도 만들 수 있게 된다.
- **브라우저 관리 서비스를 따로 둔다**: 상태와 권한이 두 곳으로 나뉘고 사용자 인증을 다시 해야 한다.
- **noVNC 로 화면을 연다**: X 화면과 VNC 서버를 거쳐 메모리가 늘고, 휴대폰에서 화면이 작고 한글 입력이 잘 넘어가지 않는다.
- **WebRTC 로 화면을 연다**: 화질과 지연은 가장 낫지만 구성 요소가 가장 많다.
- **CDP 를 웹까지 연다**: 웹 코드가 브라우저에서 무엇이든 실행할 수 있게 된다.
- **멈출 때 컨테이너를 남긴다**: 다시 켜기는 빠르지만 이미지 교체가 반영되지 않고 표와 실제 상태가 어긋날 자리가 는다.

## 감수하는 점

- 사람이 치는 글은 웹과 Control Plane 을 지나 브라우저로 간다.
- 브라우저 하나가 수백 MB 를 쓴다. 동시에 켤 수와 자동 중지로 상한을 둔다.
- Chromium 은 자체 sandbox 없이 돈다. 경계는 컨테이너다.
- 화면에는 페이지 영역만 보인다. 주소 창과 탭 줄은 보이지 않고, 사이트의 확인 창은 화면이 따로 그린다.

---

- **Date**: 2026-10-07
- **status**: `accepted`
- **정한 사람**: 사용자(이슈 #245)
- **관련 코드**: [`UserBrowserService`](../../../backend/core/src/main/java/com/bifos/assistant/browser/application/UserBrowserService.java), [`UserBrowserSweeper`](../../../backend/core/src/main/java/com/bifos/assistant/browser/application/UserBrowserSweeper.java)
- **관련 결정**: [ADR-20261207 / browser-image-headful](ADR-20261207-browser-image-headful.md), [ADR-20261209 / browser-service](ADR-20261209-browser-service.md)
