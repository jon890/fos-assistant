# web ADR 목록

화면(`web/`) 한 층의 코드가 지키는 결정이다.
여러 모듈에 걸친 결정과 둘 곳, 작성 규칙은 [`docs/adr/INDEX.md`](../../../docs/adr/INDEX.md) 가 갖는다.

## 결정 목록

| 식별자 | 제목 | 상태 |
| --- | --- | --- |
| [ADR-009](ADR-009-에이전트의-답은-신뢰하지-않는-글로-그린다.md) | 에이전트의 답은 신뢰하지 않는 글로 그린다 | Accepted |
| [ADR-023](ADR-023-화면-컴포넌트는-shadcn-ui-를-저장소에-복사해-쓴다.md) | 화면 컴포넌트는 shadcn/ui 를 저장소에 복사해 쓴다 | Accepted. 색 값을 그대로 둔다는 부분은 ADR-051 이 대체한다 |
| [ADR-051](ADR-051-화면-색은-새벽-보라로-바꾸고-강조-색은-누를-것과-고른-것과-초점에만-쓴다.md) | 화면 색은 새벽 보라로 바꾸고 강조 색은 누를 것과 고른 것과 초점에만 쓴다 | Accepted. ADR-023 의 색 값 부분을 대체한다. 팔레트, 강조 색을 쓰는 곳, 모서리는 [ADR-20261203 / warm-palette](ADR-20261203-warm-palette.md) 가 대체한다 |
| [ADR-087](ADR-087-같은-도구의-승인-줄은-묶음으로-보이고-상시-허락을-줄-수-있는-줄만-한꺼번에-승인한다.md) | 같은 도구의 승인 줄은 묶음으로 보이고 상시 허락을 줄 수 있는 줄만 한꺼번에 승인한다 | Accepted. ADR-050 의 승인 카드에 화면 쪽 조건을 더한다 |
| [ADR-20261112 / handoff-drawer](ADR-20261112-handoff-drawer.md) | 화면 넘기기 카드는 새 창 대신 대화 위 옆 패널에 "내 브라우저" 를 띄운다 | Accepted. [ADR-20261111 / connector-handoff](../../../docs/adr/ADR-20261111-connector-handoff.md) 의 카드가 새 창을 여는 부분을 대체한다. 패널을 저절로 여는 부분은 사용자 결정(2026-12-02)으로 없앴다. |
| [ADR-20261113 / todo-tab](ADR-20261113-todo-tab.md) | 승인 카드와 넘기기 카드는 입력창 위에서 옆 패널의 "할 일" 탭으로 옮기고 입력창 위에는 한 줄만 남긴다 | Accepted. `connector-policy.md` 의 승인 영역 40% 규칙을 대체한다. 입력창 위 "할 일 N건" 한 줄은 [기본 대화 하나 스펙](../../../docs/features/chat/single-chat-ui/spec.md) DECISION45, DECISION53 이 위 막대의 한 줄과 "할 일" 단추로 바꿨다 |
| [ADR-20261117 / dev-docs-image](ADR-20261117-dev-docs-image.md) | 개발 문서는 배포 커밋의 문서 폴더를 웹 이미지에 복사해 읽기 전용으로 보인다 | Accepted |
| [ADR-20261203 / warm-palette](ADR-20261203-warm-palette.md) | 화면 색은 따뜻한 동반자로 바꾸고 주색을 사람 말풍선에도 쓴다 | Accepted. [ADR-051](ADR-051-화면-색은-새벽-보라로-바꾸고-강조-색은-누를-것과-고른-것과-초점에만-쓴다.md) 의 팔레트, 강조 색을 쓰는 곳, 모서리를 대체한다 |

## 보관

결정 전체가 대체되거나 퇴역한 ADR 이다. 파일은 `archive/` 에 있다.

| 식별자 | 제목 | 상태 |
| --- | --- | --- |
| [ADR-074](archive/ADR-074-지금-화면은-원래-기록을-읽어-만든-view-이고-정해진-카드-넷만-그린다.md) | 지금 화면은 원래 기록을 읽어 만든 view 이고 정해진 카드 다섯을 그린다 | Retired. [기본 대화 하나 스펙](../../../docs/features/chat/single-chat-ui/spec.md) DECISION7, DECISION43 으로 화면을 지웠다. 판정 API 는 관리자 지표가 읽어 남았다 |
