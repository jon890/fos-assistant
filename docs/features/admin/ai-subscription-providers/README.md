# ChatGPT 와 Grok 구독을 단추로 연결하기

상태: 설계까지

covers: `docs/features/admin/ai-subscription-providers/spec.md`, `docs/features/admin/ai-subscription-providers/design.md`

사용자가 설정 "AI 구독" 에서 자기 ChatGPT 와 Grok 구독을 연결하는 기능이다. "연결" 을 누르면 코드가 나오고, 그 회사 화면에서 승인하면 토큰을 옮기지 않아도 연결된다. Claude 는 지금처럼 토큰을 붙여 넣는다.

아직 구현하지 않았다. 스펙에 [사용자에게 물을 것](spec.md#사용자에게-물을-것)이 남아 있다.

요구와 결정은 [스펙](spec.md), 지금 흐름과 바꿀 흐름의 그림은 [흐름](flow.md), 토큰을 갱신하고 저장하는 방법과 PR 순서는 [기술 설계](design.md)가 갖는다.

지금 동작하는 토큰 저장과 모델 고르기는 [Claude 구독으로 에이전트 돌리기](../claude-subscription/README.md)가 갖는다. 이 기능은 그 장치를 넓히고 새 장치를 따로 만들지 않는다.
