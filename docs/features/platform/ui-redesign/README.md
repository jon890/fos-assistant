# 화면 테마와 메뉴

상태: 일부 구현

가족이 각자 화면의 테마 팩을 고르고, 자주 쓰는 화면을 네 메뉴에서 바로 여는 기능이다. 기본 팩은 "물유리" 다.

covers: `docs/features/platform/ui-redesign/spec.md`, `web/src/themes/`, `web/scripts/generate-theme-packs.mts`, `web/src/components/shell/appearance.tsx`, `web/src/components/shell/admin-shell.tsx`, `web/src/components/shell/places.tsx`, `web/src/components/chat/add-menu.tsx`, `web/src/components/chat/use-composer-inset.ts`, `web/src/components/settings/appearance-settings.tsx`, `web/src/lib/appearance-api.ts`, `web/src/lib/appearance-cookie.ts`, `web/src/lib/latest-save.ts`, `web/src/app/api/appearance/`, `backend/user/src/main/java/com/bifos/assistant/user/application/ThemePackService.java`, `backend/user/src/main/java/com/bifos/assistant/user/infra/ThemePackRepository.java`

요구와 결정, 나눠 바꾸는 순서는 [스펙](spec.md) 이, 테마 팩의 구조와 저장은 [기술 설계](design.md) 가 갖는다.
설계의 PR 8 까지와 PR 12(관리자 메뉴), PR 13(개발 문서를 관리자만 여는 일)을 구현했다. 메뉴와 입력창, 비서 이름표가 화면 위에 떠 있고 대화가 그 뒤로 화면 전체를 쓴다. 메뉴는 휴대폰에서 아래, 넓은 화면에서 위쪽 가운데이고 네 곳은 대화, 할 일, 연결, 설정이다. 모델은 입력창의 더하기 메뉴에서 고른다. 관리자 메뉴는 요약, 품질, 비용, 비서, 사용자와 자원 다섯 줄이고, 뒤의 두 줄은 전부터 쓰던 주소를 탭으로 연다([관리자 영역](../../admin/admin-area/README.md)). 화면의 색과 그림자, 글자 크기, 모서리, 기본 단추의 높이는 팩 파일에서 만든다. 설정의 "화면 모양" 에서 물유리, 큰 글자, 살구 가운데 하나를 고르면 저장 단추 없이 바로 바뀌고 "되돌리기" 로 앞의 팩으로 돌아간다. 화면 밝기와 "투명도 줄이기" 도 이 화면에 있다. 고른 적이 없으면 물유리다. 고른 팩은 계정에 저장해 같은 사람의 다른 기기에서도 첫 화면부터 보이고, 저장하지 못하면 앞의 팩으로 돌아가 알린다. 이 기기의 쿠키에도 남겨 로그인 화면과 내 정보를 읽지 못한 화면에 쓴다. 밝기와 투명도는 이 기기에만 남는다. 내용 위에 떠서 뒤가 비칠 수 있는 면은 유리 클래스(`.glass`) 하나로 그리며, 메뉴와 입력창, 비서 이름표, 창이 쓴다. 작은 단추와 링크의 누르는 자리는 44px 이고, 글자를 200%로 키우거나 큰 글자 팩을 써도 360px 폭의 주요 화면에서 메뉴 이름과 단추 글자가 잘리지 않는다. 살구 팩의 색을 고른 근거는 [따뜻한 동반자 화면](../../chat/warm-companion/README.md) 이, 지금의 메뉴는 [기본 대화 하나와 아래 탭 바](../../chat/single-chat-ui/README.md) 가 갖는다.
