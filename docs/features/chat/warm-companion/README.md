# 따뜻한 동반자 화면

상태: 일부 구현

covers: `web/src/app/globals.css`, `web/src/components/ui/button.tsx`, `web/src/components/ui/tabs.tsx`, `web/src/components/ui/skeleton.tsx`, `web/src/components/chat/markdown-components.tsx`, `web/src/components/chat/ask-card.tsx`, `web/src/components/chat/approval-card.tsx`

모든 화면이 따뜻한 동반자 팔레트를 쓴다. 라이트는 살구빛 미색 바탕에 진한 살구빛 주색, 다크는 짙은 갈색 바탕에 밝은 살구빛 주색이고, 화면 밝기 설정은 그대로다.
본문 글자는 바탕과 7:1, 그 밖의 글자는 4.5:1 을 넘는다. 마우스를 올린 자리, 고른 줄, 비활성 단추처럼 바탕으로 상태를 보이는 곳은 `accent` 를 쓰고, 답 본문의 링크는 글자색에 늘 밑줄이다.
값과 근거는 [ADR-20261203 / warm-palette](../../../../web/docs/adr/ADR-20261203-warm-palette.md) 가 갖는다.

선택 카드와 승인 단추 묶음(PR2), 답 안의 정리된 결과(PR3), 대화 화면의 말풍선과 입력창, 탭 바(PR4)는 구현 전이다. 범위와 인수 조건은 [스펙](spec.md)이, 바꿀 모듈과 형식, 검증 기준은 [설계](design.md)가 갖는다.

화면의 자리(아래 탭 바, 위 막대 한 줄, 기본 대화 하나)는 [기본 대화 하나와 아래 탭 바](../single-chat-ui/README.md) 에 있다.
