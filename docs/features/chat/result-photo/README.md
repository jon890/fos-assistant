# 결과 항목 사진

상태: 구현됨

비서가 상품을 찾아 결과 카드로 보여 줄 때 상품마다 사진을 함께 보이는 기능이다.

covers: `backend/core/src/main/java/com/bifos/assistant/chat/photo/`, `web/src/components/chat/result-item-photo.tsx`, `web/src/app/api/chat/conversations/[conversationId]/messages/[messageId]/photo/route.ts`

요구와 결정은 스펙 [`result-photo/spec.md`](spec.md) 가 갖는다. 결과 카드의 칸과 모양은 [따뜻한 대화 설계](../warm-companion/design.md) 의 "결과 블록(PR3)" 이 갖는다.
어느 사진을 보일지는 모델이 정해 답의 `<item image="https://...">` 에 쓴다. 검색 결과에 사진 주소가 없으면 모델이 고른 후보의 상품 페이지를 `product_page_read` 로 읽어 얻는다. 서버는 그 답에 적힌 주소만 받아 메모리에 잠시 두고 화면에 전하며, 공개 웹 주소와 그림 형식, 크기, 기간만 본다.
사진을 받는 검사는 [비서가 찾은 사진](../agent-found-image/README.md) 의 링크 사진 받기를 그대로 쓴다.

사진을 고르고 받아 보이기까지의 실제 흐름과 규칙은 [흐름 문서](flow.md) 가 그림과 함께 갖는다.

처음 볼 곳은 이렇다.

- 모델 지시: `InstructionCatalog.RESULT_BLOCK`, `InstructionCatalog.ANSWER_FORMAT`(글은 DB)
- 상품 페이지에서 사진 주소 얻기: `hermes/plugins/fos-ctx/product_page_photos.py`
- 그 답에 적힌 주소인지와 보이는 기간: `AnswerPhotoService`
- 받기와 메모리 보관: `PhotoKeeper`
- 화면: `web/src/components/chat/result-item-photo.tsx`, 파서 `web/src/lib/result-block.ts` 의 `image`

## 다른 기능이 쓰는 법

`PhotoKeeper` 는 누가 어떤 주소를 받아도 되는지 보지 않는다. 받기, 한 장 상한, 보관 기간, 전체 상한만 맡는다.
다른 카드(구매 선택 카드의 옵션 사진 같은 것)가 쓰려면 그 카드가 자기 저장 자리에서 그 주소를 확인하는 경로를 따로 두고 `PhotoKeeper.read` 를 부른다.
