# ChatGPT 와 Grok 구독을 단추로 연결하기

상태: 일부 구현

covers: `hermes/model-providers/grok-subscription/`, `hermes/plugins/dashboard-profile-api/model_provider_logins.py`, `hermes/plugins/dashboard-profile-api/xai_login.py`, `hermes/plugins/dashboard-profile-api/hermes_models.py`, `backend/core/src/main/java/com/bifos/assistant/subscription/application/service/SubscriptionLoginService.java`, `backend/core/src/main/java/com/bifos/assistant/subscription/application/service/SubscriptionLoginWaiter.java`

사용자가 설정 "AI 구독" 에서 자기 ChatGPT 와 Grok 구독을 연결하는 기능이다. "연결" 을 누르면 코드가 나오고, 그 회사 화면에서 승인하면 토큰을 옮기지 않아도 연결된다. Claude 는 지금처럼 토큰을 붙여 넣는다.

Grok 의 Hermes 쪽과, 연결을 시작하고 저장하는 Control Plane 이 들어왔다. Control Plane 은 코드를 받아 승인을 기다리고, 구독을 한 번 확인한 뒤 토큰을 암호화해 저장한다.

토큰의 갱신과 화면은 아직 없다. Grok 선언도 목록에 내지 않으므로 관리자와 사용자에게 보이는 것은 없다. 갱신, 화면, ChatGPT 차례로 만든다.

요구와 결정은 [스펙](spec.md), 지금 흐름과 바꿀 흐름의 그림은 [흐름](flow.md), 토큰을 갱신하고 저장하는 방법과 PR 순서는 [기술 설계](design.md)가 갖는다.

지금 동작하는 토큰 저장과 모델 고르기는 [Claude 구독으로 에이전트 돌리기](../claude-subscription/README.md)가 갖는다. 이 기능은 그 장치를 넓히고 새 장치를 따로 만들지 않는다.
