# 화면 테마와 메뉴

상태: 일부 구현

가족이 각자 화면의 테마 팩을 고르고, 자주 쓰는 화면을 네 메뉴에서 바로 여는 기능이다. 기본 팩은 "물유리" 다.

covers: `docs/features/platform/ui-redesign/spec.md`, `web/src/themes/`, `web/scripts/generate-theme-packs.mts`, `web/src/components/shell/appearance.tsx`, `web/src/components/shell/admin-shell.tsx`, `web/src/components/shell/places.tsx`, `web/src/components/shell/archive-tabs.tsx`, `web/src/components/shell/settings-button.tsx`, `web/src/components/agent/agent-group.tsx`, `web/src/components/chat/add-menu.tsx`, `web/src/components/chat/use-composer-inset.ts`, `web/src/components/settings/appearance-settings.tsx`, `web/src/lib/appearance-api.ts`, `web/src/lib/appearance-cookie.ts`, `web/src/lib/latest-save.ts`, `web/src/app/api/appearance/`, `backend/user/src/main/java/com/bifos/assistant/user/application/ThemePackService.java`, `backend/user/src/main/java/com/bifos/assistant/user/infra/AppUserRepository.java`

요구와 결정, 나눠 바꾸는 순서는 [스펙](spec.md) 이, 테마 팩의 구조와 저장은 [기술 설계](design.md) 가 갖는다.
설계의 PR 8 까지와 PR 10(메뉴 옮기기), PR 11a(사진과 파일의 한 화면), PR 11b(할 일 화면), PR 11c(연결 화면), PR 12(관리자 메뉴)를 구현했다. PR 9(대화와 카드)는 로그인, 간편인증, 구매, 넘기기, 할 일 카드를 빼고 구현했다. 메뉴와 입력창, 비서 이름표가 화면 위에 떠 있고 대화가 그 뒤로 화면 전체를 쓴다. 메뉴는 휴대폰에서 아래, 넓은 화면에서 위쪽 가운데이고 네 곳은 대화, 할 일, 보관함, 연결이다. 설정은 모든 사용자 화면의 오른쪽 위에 있는 이름 단추로 연다. 보관함은 파일이 먼저 열리고 탭으로 기억을 연다. 파일 화면은 최근 사진 두 줄과 파일을 함께 보이고 "모두 보기" 로 날짜별 사진 격자를 연다([파일 공간](../../agent/workspace/README.md)). 할 일 화면은 다음 일을 정하는 데 쓰는 값만 보이고, 완료한 맡긴 일은 무슨 일이었는지를 이름으로 보인다. 연결 화면은 값이 없는 칸과 제목이 이미 말한 이름, 저장 상태를 그리지 않는다. 예약 작업과 작업 기록은 할 일에서, 함께 일하는 비서는 연결에서 연다. 대화의 카드 안 칸은 화면 바탕색 대신 카드 색을 쓰고, 연결 카드는 서비스 이름을 제목에만 적는다. 화면의 주소는 전과 같다. 모델은 입력창의 더하기 메뉴에서 고른다. 관리자 메뉴는 요약, 품질, 비용, 비서, 사용자와 자원 다섯 줄이고, 뒤의 두 줄은 전부터 쓰던 주소를 탭으로 연다([관리자 영역](../../admin/admin-area/README.md)). 화면의 색과 그림자, 글자 크기, 모서리, 기본 단추의 높이는 팩 파일에서 만든다. 설정의 "화면 모양" 에서 물유리, 큰 글자, 살구 가운데 하나를 고르면 저장 단추 없이 바로 바뀌고 "되돌리기" 로 앞의 팩으로 돌아간다. 화면 밝기와 "투명도 줄이기" 도 이 화면에 있다. 고른 적이 없으면 물유리다. 고른 팩은 계정에 저장해 같은 사람의 다른 기기에서도 첫 화면부터 보이고, 저장하지 못하면 앞의 팩으로 돌아가 알린다. 이 기기의 쿠키에도 남겨 로그인 화면과 내 정보를 읽지 못한 화면에 쓴다. 밝기와 투명도는 이 기기에만 남는다. 내용 위에 떠서 뒤가 비칠 수 있는 면은 유리 클래스(`.glass`) 하나로 그리며, 메뉴와 입력창, 비서 이름표, 이름 단추, 창이 쓴다. 작은 단추와 링크의 누르는 자리는 44px 이고, 글자를 200%로 키우거나 큰 글자 팩을 써도 360px 폭의 주요 화면에서 메뉴 이름과 단추 글자가 잘리지 않는다. 살구 팩의 색을 고른 근거는 [따뜻한 동반자 화면](../../chat/warm-companion/README.md) 이, 지금의 메뉴는 [기본 대화 하나와 아래 탭 바](../../chat/single-chat-ui/README.md) 가 갖는다.

## 정한 규칙

색의 값은 팩 파일이 갖는다. 아래는 모든 팩과 두 밝기가 함께 지키는 규칙이다.

- **주색을 쓰는 곳**: 주 단추, 지금 고른 것, 켜진 스위치, 초점 테두리, 사람이 보낸 말풍선, 답과 마크다운의 소제목과 굵은 글, 목록 표시에만 쓴다. 다른 곳에도 쓰면 지금 누를 것이 무엇인지 흐려진다(2026-12-03, 소제목과 굵은 글, 목록 표시는 사용자 2026-12-27).
- **상태**: 성공, 주의, 위험은 주색이 아니라 의미 색으로 보이고 아이콘을 함께 쓴다. 색을 구분하기 어려운 사람도 뜻을 읽어야 한다(2026-12-04).
- **맡긴 일의 상태**: 끝남은 `success`, 확인 필요는 `warning` 의 옅은 바탕 알약이다. 그 밖의 상태는 글자로 둔다(사용자 2026-12-27).
- **링크**: 대화와 마크다운의 링크는 `link` 색 글자(굵기 500)에 `link-underline` 색 밑줄을 늘 긋는다. 글자색에 밑줄만 긋던 2026-12-03 결정은 링크가 본문과 구분되지 않아 바꿨다. 밑줄은 색만으로 링크를 구분하지 않게 하려고 남긴다(사용자 2026-12-27). 모양은 [`link-class.ts`](../../../../web/packages/shared/src/lib/link-class.ts) 한 곳이 갖는다.
- **상자 안의 카드**: 대화의 부탁 상자 안에서는 카드에 테두리와 그림자, 바탕을 두지 않고 위의 얇은 선으로만 나눈다. 대화 밖의 카드는 그대로다. 상자와 카드가 겹겹이 테두리를 두르면 한 부탁으로 읽히지 않는다(사용자 2026-12-27).
- **글자의 대비**: 본문은 바탕과 7:1, 그 밖의 글자는 4.5:1 을 넘는다. 어르신도 읽을 수 있어야 한다(2026-12-03).
- **테두리의 대비**: 입력칸과 초점 테두리는 바탕과 3:1 을 넘는다. 어디에 쓰는지 보여야 한다(2026-12-03).
- **옅은 바탕 위의 설명**: 옅은 주색, 알약, 고른 줄 위에는 `foreground-soft` 를 쓴다. 보조 글자색은 그 위에서 대비가 모자란다(2026-12-03).
- **의미 색 글자의 바탕**: 그 색의 `-soft` 나 `background`, `card`, `popover`, 유리 위에만 쓴다. 대비를 확인하는 바탕이 이것뿐이다(2026-12-04).
- **상태를 알리는 바탕**: `accent` 를 쓴다. `muted` 는 화면 바탕과 거의 같아 고른 줄이나 비활성 단추가 보이지 않는다(2026-12-03).
- **비활성 단추**: 주색을 투명하게 흐리지 않고 `accent` 바탕을 쓴다. 답한 선택 카드와 닫힌 카드만 투명하게 흐린다(2026-12-03).

대비는 [`theme-contrast.ts`](../../../../web/test/unit/theme-contrast.ts) 의 짝으로 모든 팩을 검사한다.
