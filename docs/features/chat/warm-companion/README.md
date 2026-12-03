# 따뜻한 동반자 화면

상태: 일부 구현

covers: `web/src/app/globals.css`, `web/src/components/ui/button.tsx`, `web/src/components/ui/tabs.tsx`, `web/src/components/ui/skeleton.tsx`, `web/src/components/chat/markdown-components.tsx`, `web/src/components/chat/ask-card.tsx`, `web/src/components/chat/approval-card.tsx`, `web/src/components/chat/answer-body.tsx`, `web/src/components/chat/checkout-summary.tsx`, `web/src/components/chat/content-draft-save-card.tsx`, `web/src/components/chat/task-card-menu.tsx`, `web/src/lib/ask.ts`, `web/src/lib/approve-label.ts`, `web/src/components/chat/ask-option.tsx`, `web/src/components/chat/approval-buttons.tsx`, `backend/src/main/java/com/bifos/assistant/chat/turn/application/AskFormat.java`

모든 화면이 따뜻한 동반자 팔레트를 쓴다. 라이트는 살구빛 미색 바탕에 진한 살구빛 주색, 다크는 짙은 갈색 바탕에 밝은 살구빛 주색이고, 화면 밝기 설정은 그대로다.
본문 글자는 바탕과 7:1, 그 밖의 글자는 4.5:1 을 넘는다. 마우스를 올린 자리, 고른 줄, 비활성 단추처럼 바탕으로 상태를 보이는 곳은 `accent` 를 쓰고, 답 본문의 링크는 글자색에 늘 밑줄이다.
값과 근거는 [ADR-20261203 / warm-palette](../../../../web/docs/adr/ADR-20261203-warm-palette.md) 가 갖는다.

비서가 묻는 선택 카드는 질문마다 선택지의 모양을 보고 목록 행(설명이 있을 때), 알약 칩(여러 개 고르기와 이모지가 일부일 때), 큰 이모지 타일(모든 선택지에 이모지가 있을 때) 가운데 하나로 그린다. 추천 선택지는 맨 앞에 "추천" 표시와 함께 골라 두고, 고른 선택지는 주색 테두리와 체크 표시로도 구분한다. 질문이 하나이고 하나만 고르는 카드는 누르면 바로 보낸다. 답한 카드는 고른 것만 강조하고 "답했어요" 와 보낸 답을, 답하지 않은 채 새 답이 온 카드는 흐려진 채 "새 질문이 와서 지난 카드는 닫혔어요" 를 보인다. 동작과 형식은 [대화](../chat/README.md) 의 선택 카드 절이 갖는다.
승인 카드와 원고 저장 카드, 맡긴 일 그만두기 확인 창은 같은 높이와 폭의 두 단추를 둔다. 왼쪽이 "그만두기", 오른쪽이 동작마다 정한 승인 단추(`approveLabel`)다. 구매 승인 카드는 상품 이름과 예상 합계를 크게 두고 "결제는 직접 해 주세요" 초록 띠를 붙인다. 품질 묶음 `warm-companion` 이 선택 카드 문항을 갖는다.

답 안의 정리된 결과(PR3), 대화 화면의 말풍선과 입력창, 탭 바(PR4)는 구현 전이다. 범위와 인수 조건은 [스펙](spec.md)이, 바꿀 모듈과 형식, 검증 기준은 [설계](design.md)가 갖는다.

화면의 자리(아래 탭 바, 위 막대 한 줄, 기본 대화 하나)는 [기본 대화 하나와 아래 탭 바](../single-chat-ui/README.md) 에 있다.
