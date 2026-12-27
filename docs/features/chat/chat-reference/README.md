# 대화 답장

상태: 구현됨

사용자가 대화의 메시지나 그림을 집어 「답장」 해서, 비서가 집은 글과 그림을 보고 답하게 하는 기능이다.

covers: `backend/core/src/main/java/com/bifos/assistant/chat/reply/`, `web/src/components/chat/reply-*`, `web/src/components/chat/use-reply-target.ts`, `web/src/lib/reply.ts`

요구와 결정은 스펙 [`chat-reference/spec.md`](spec.md), 구조는 설계 [`chat-reference/design.md`](design.md) 가 갖는다.
같은 대화 안의 메시지와 그림만 집는다. 대화가 [기본 대화](../single-chat-ui/README.md) 하나라 다른 대화로 가져오는 길은 두지 않는다.
지금의 대화 화면은 [대화](../chat/README.md), 그림을 바탕과 참고로 쓰는 길은 [비서가 만든 이미지](../generated-image/README.md), 사진 첨부와 결과물 파일의 보관 규칙은 [첨부](../attachment/README.md) 가 갖는다.

보내기와 검사, 실행 입력, 이력의 인용 상자의 실제 흐름과 규칙은 [흐름 문서](flow.md) 가 그림과 함께 갖는다.

처음 볼 곳은 이렇다.

- 검사: `ReplyTargets`
- 실행 입력: `ReplyInput`
