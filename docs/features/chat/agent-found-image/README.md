# 비서가 찾은 사진

상태: 구현됨

비서가 웹에서 찾은 상품이나 사물, 장소의 사진을 그림의 바탕이나 참고 그림으로 쓰는 기능이다.

covers: `backend/core/src/main/java/com/bifos/assistant/chat/conversation/application/FoundLinks.java`, `backend/core/src/main/java/com/bifos/assistant/mcp/tool/image/application/ImageSourceService.java`, `backend/core/src/main/java/com/bifos/assistant/mcp/tool/link/application/FoundLinkService.java`, `hermes/plugins/fos-ctx/found_links.py`

요구와 결정은 스펙 [`agent-found-image/spec.md`](spec.md), 구조는 설계 [`agent-found-image/design.md`](design.md) 가 갖는다.
비서가 웹 검색과 페이지 읽기 결과에 나온 주소를 `link:` 로 가리키면 사용자가 보낸 링크와 같은 검사로 그 사진을 받는다(PR1).
상품이나 사물, 장소의 이름만 들어도 비서가 사진을 찾아 고르고, 받지 못하면 다른 사진으로 다시 시도하며, 답에 출처 링크를 적는다. 찾은 사진을 쓴 그림은 「그림 지시문 보기」 의 참고한 링크에 「비서가 찾음」 이 붙는다(PR2).

찾은 주소를 기록하고 받기까지의 실제 흐름과 규칙은 [흐름 문서](flow.md) 가 그림과 함께 갖는다.

처음 볼 곳은 이렇다.

- 결과에서 주소 뽑기: `hermes/plugins/fos-ctx/found_links.py`
- 상품 페이지 읽기: `hermes/plugins/fos-ctx/product_page.py`
