# 내 브라우저 ADR 목록

사용자마다 하나씩 띄우는 브라우저의 이미지와 그 안의 서비스(`browser/`)가 지키는 결정, Control Plane 이 그 브라우저를 다루는 규칙을 둔다.
무엇을 ADR 로 두는지와 문서의 모양은 [`docs/adr/INDEX.md`](../../../docs/adr/INDEX.md) 가 갖는다.

<!-- adr-list begin: scripts/docs/adr-index.ts 가 만든다. 고치지 말고 ADR 을 고친 뒤 그 스크립트를 돌린다. -->

## 결정 목록

결론이 `-` 인 문서는 아직 [새 모양](../../../docs/adr/INDEX.md#문서-하나의-모양)으로 다시 쓰지 않았다. 다른 ADR 이 고친 부분은 `scripts/docs/adr-old-form.json` 의 설명을 본다.

| 식별자 | 제목 | 결론 | 상태 |
| --- | --- | --- | --- |
| [ADR-20261007 / user-browser](ADR-20261007-user-browser.md) | 사용자마다 브라우저 하나를 Control Plane 이 띄우고, 로그인은 그 사용자의 프로필 폴더에만 남긴다 | 브라우저는 사용자마다 컨테이너 하나다. | Accepted |
| [ADR-20261111 / connector-handoff](ADR-20261111-connector-handoff.md) | 플러그인이 사람 손이 필요한 화면을 만나면 오류가 아닌 결과로 돌려주고, Hermes 의 hook 이 Control Plane 에 알린다 | 카드의 종류와 알림은 모델이 쓴 글이 아니라 플러그인 결과의 `handoff` 칸에서만 나온다. | Accepted |
| [ADR-20261116 / browser-lock](ADR-20261116-browser-lock.md) | "내 브라우저" 는 에이전트와 사람 가운데 하나만 쓰고, 사람이 쓰는 동안 에이전트의 조작은 거절해 사람에게 화면을 넘긴다 | - | Accepted |
| [ADR-20261128 / agent-browser](ADR-20261128-agent-browser.md) | 비서는 Control Plane 이 직접 주는 도구로만 요청한 사람의 브라우저를 쓴다 | 비서가 브라우저를 다루는 길은 Control Plane MCP 의 내장 도구 하나다. | Accepted |
| [ADR-20261201 / saved-login](ADR-20261201-saved-login.md) | 사이트 로그인 정보는 주인의 데이터 key 로 감싸 보관하고, 꺼낼 때마다 값 없이 기록한다 | - | Accepted |
| [ADR-20261205 / browser-turn](ADR-20261205-browser-turn.md) | 브라우저를 쓰려는 실행은 Control Plane 메모리의 줄에 서서 사용자마다 한 건씩 쓴다 | 줄은 데이터베이스가 아니라 메모리에 둔다. | Accepted |
| [ADR-20261207 / browser-image-headful](ADR-20261207-browser-image-headful.md) | 브라우저 이미지를 이 저장소에 두고 Chromium 을 가상 디스플레이에 실제 창으로 띄운다 | Chromium 을 headless 로 띄우지 않고 되돌리는 설정도 두지 않는다. | Accepted |
| [ADR-20261208 / browser-owner](ADR-20261208-browser-owner.md) | 브라우저는 사람 차지와 차례 줄의 쥔 쪽으로 정한 주인 하나만 조작한다 | - | Accepted |
| [ADR-20261209 / browser-service](ADR-20261209-browser-service.md) | 브라우저 조작은 컨테이너 안의 서비스가 하고, 해도 되는지는 Control Plane 이 정한다 | 브라우저 컨테이너 안에 TypeScript 서비스를 두고 화면 읽기, 누르기, 로그인 값 넣기, 원격 화면을 모두 맡긴다. | Accepted |
| [ADR-20261210 / browser-single-screen](ADR-20261210-browser-single-screen.md) | 브라우저에는 화면 하나만 두고, 비서와 사람이 탭 번호 없이 그 화면을 함께 쓴다 | 도구와 원격 화면은 늘 "지금 화면" 하나를 다룬다. | Accepted |
| [ADR-20261223 / assistant-login-loop](ADR-20261223-assistant-login-loop.md) | 로그인 화면도 대화하던 비서가 다루고, 서버는 비밀값 넣기와 안전 경계만 갖는다 | 로그인만 판단하는 모델 실행을 따로 두지 않는다. | Accepted |
| [ADR-20261226 / browser-host-contract](ADR-20261226-browser-host-contract.md) | 브라우저를 어디에 띄우든 비서는 번호 하나로만 가리키고, 화면은 늘 우리 서비스가 다룬다 | 브라우저를 켜고 보관하는 일을 화면을 다루는 일과 나눠, 띄우는 곳을 바꿔도 비서의 코드를 고치지 않는다. | Accepted |

<!-- adr-list end -->
