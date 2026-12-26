# browser-image ADR 목록

사용자의 브라우저를 띄우고 다루는 결정이다. 브라우저 이미지와 서비스(`browser-image/`), 그것을 부르는 Control Plane, 사람에게 화면을 넘기는 길이 함께 지킨다.
사람과 비서 가운데 누가 브라우저를 쥐는지, 로그인 정보를 어떻게 보관하는지 같은 나머지 결정과 작성 규칙은 [`docs/adr/INDEX.md`](../../../docs/adr/INDEX.md) 가 갖는다.

## 결정 목록

| 식별자 | 제목 | 상태 |
| --- | --- | --- |
| [ADR-20261007 / user-browser](ADR-20261007-user-browser.md) | 사용자마다 브라우저 하나를 Control Plane 이 띄우고, 로그인은 그 사용자의 프로필 폴더에만 남긴다 | Accepted |
| [ADR-20261111 / connector-handoff](ADR-20261111-connector-handoff.md) | 플러그인이 사람 손이 필요한 화면을 만나면 오류가 아닌 결과로 돌려주고, Hermes 의 hook 이 Control Plane 에 알린다 | Accepted |
| [ADR-20261128 / agent-browser](ADR-20261128-agent-browser.md) | 비서는 Control Plane 이 직접 주는 도구로만 요청한 사람의 브라우저를 쓴다 | Accepted |
| [ADR-20261205 / browser-turn](ADR-20261205-browser-turn.md) | 브라우저를 쓰려는 실행은 Control Plane 메모리의 줄에 서서 사용자마다 한 건씩 쓴다 | Accepted |
| [ADR-20261207 / browser-image-headful](ADR-20261207-browser-image-headful.md) | 브라우저 이미지를 이 저장소에 두고 Chromium 을 가상 디스플레이에 실제 창으로 띄운다 | Accepted |
| [ADR-20261209 / browser-service](ADR-20261209-browser-service.md) | 브라우저 조작은 컨테이너 안의 서비스가 하고, 해도 되는지는 Control Plane 이 정한다 | Accepted |
| [ADR-20261210 / browser-single-screen](ADR-20261210-browser-single-screen.md) | 브라우저에는 화면 하나만 두고, 비서와 사람이 탭 번호 없이 그 화면을 함께 쓴다 | Accepted |
| [ADR-20261223 / assistant-login-loop](ADR-20261223-assistant-login-loop.md) | 로그인 화면도 대화하던 비서가 다루고, 서버는 비밀값 넣기와 안전 경계만 갖는다 | Accepted. 일부만 구현했다 |
| [ADR-20261226 / browser-host-contract](ADR-20261226-browser-host-contract.md) | 브라우저를 갖고 있는 곳을 번호 하나로 나누고 화면은 어디서나 우리 서비스가 다룬다 | Accepted. 아직 구현하지 않음 |
