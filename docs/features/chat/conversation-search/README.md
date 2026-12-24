# 지난 대화 찾기

상태: 구현됨

covers: `docs/features/chat/conversation-search/spec.md`, `docs/features/chat/conversation-search/design.md`

"지난번에 얘기한 그 식당 어디였지?" 처럼 앞 대화를 가리키면 비서가 그 사용자 자신의 지난 대화를 찾아 답하고, 그 대화 자리로 가는 링크를 함께 보이는 기능이다.

요구와 결정은 [스펙](spec.md)이, 지금 흐름과 바꿀 흐름의 그림은 [흐름 문서](flow.md)가, 찾는 방법의 비교와 권한 경계, PR 나눔은 [기술 설계](design.md)가 갖는다.

비서가 두 도구 `conversation_search`, `conversation_read` 로 찾아 읽는다. 답의 대화 링크는 같은 창에서 그 메시지로 간다. 실제 모델로 돌리는 확인은 아직 남아 있다.

사용자가 직접 앞 메시지를 집어 보내는 길은 [대화 답장](../chat-reference/README.md)이 갖는다.
