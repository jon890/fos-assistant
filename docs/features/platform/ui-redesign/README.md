# 화면 테마와 메뉴

상태: 일부 구현

가족이 각자 화면의 테마 팩을 고르고, 자주 쓰는 화면을 네 메뉴에서 바로 여는 기능이다. 기본 팩은 "물유리" 다.

covers: `docs/features/platform/ui-redesign/spec.md`, `web/src/themes/`, `web/scripts/generate-theme-packs.mts`

요구와 결정, 나눠 바꾸는 순서는 [스펙](spec.md) 이, 테마 팩의 구조와 저장은 [기술 설계](design.md) 가 갖는다.
설계의 PR 2 까지 구현했다. 화면의 색과 그림자, 글자 크기, 모서리, 기본 단추의 높이는 살구 팩 파일에서 만들고, 모든 사용자가 이 팩을 본다. 내용 위에 떠서 뒤가 비칠 수 있는 면은 유리 클래스(`.glass`) 하나로 그리며, 지금은 떠 있는 비서의 알약만 쓴다. 살구 팩의 유리는 비치지 않는다. 팩을 고르는 화면은 아직 없다. 지금 화면의 색은 [따뜻한 동반자 화면](../../chat/warm-companion/README.md) 이, 메뉴는 [기본 대화 하나와 아래 탭 바](../../chat/single-chat-ui/README.md) 가 갖는다.
