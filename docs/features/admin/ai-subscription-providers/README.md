# ChatGPT 와 Grok 구독을 단추로 연결하기

상태: 일부 구현

covers: `hermes/model-providers/grok-subscription/`, `hermes/plugins/dashboard-profile-api/model_provider_logins.py`, `hermes/plugins/dashboard-profile-api/xai_login.py`, `hermes/plugins/dashboard-profile-api/hermes_models.py`

사용자가 설정 "AI 구독" 에서 자기 ChatGPT 와 Grok 구독을 연결하는 기능이다. "연결" 을 누르면 코드가 나오고, 그 회사 화면에서 승인하면 토큰을 옮기지 않아도 연결된다. Claude 는 지금처럼 토큰을 붙여 넣는다.

Hermes 쪽의 Grok 부분만 들어왔다. Grok 구독으로 모델을 부르는 provider 플러그인, 로그인과 갱신과 확인 경로, 모델 목록이다. 부르는 곳이 아직 없어 화면에는 아무것도 보이지 않는다. Control Plane 과 화면을 이어서 만들고, ChatGPT 는 그다음이다.

요구와 결정은 [스펙](spec.md), 지금 흐름과 바꿀 흐름의 그림은 [흐름](flow.md), 토큰을 갱신하고 저장하는 방법과 PR 순서는 [기술 설계](design.md)가 갖는다.

지금 동작하는 토큰 저장과 모델 고르기는 [Claude 구독으로 에이전트 돌리기](../claude-subscription/README.md)가 갖는다. 이 기능은 그 장치를 넓히고 새 장치를 따로 만들지 않는다.
