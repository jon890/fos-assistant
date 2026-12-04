# 따뜻한 동반자 화면

상태: 일부 구현

covers: `web/src/app/globals.css`, `web/src/components/ui/button.tsx`, `web/src/components/ui/tabs.tsx`, `web/src/components/ui/skeleton.tsx`, `web/src/components/chat/markdown-components.tsx`, `web/src/components/chat/ask-card.tsx`, `web/src/components/chat/approval-card.tsx`, `web/src/components/chat/answer-body.tsx`, `web/src/components/chat/checkout-summary.tsx`, `web/src/components/chat/content-draft-save-card.tsx`, `web/src/components/chat/task-card-menu.tsx`, `web/src/lib/ask.ts`, `web/src/lib/approve-label.ts`, `web/src/components/chat/ask-option.tsx`, `web/src/components/chat/approval-buttons.tsx`, `backend/src/main/java/com/bifos/assistant/chat/turn/application/AskFormat.java`, `web/src/lib/answer-blocks.ts`, `web/src/lib/block-text.ts`, `web/src/lib/result-block.ts`, `web/src/lib/reply.ts`, `web/src/components/chat/result-card.tsx`, `web/src/components/chat/system-message.tsx`, `backend/src/main/java/com/bifos/assistant/context/application/ResultBlockInstructions.java`, `backend/src/main/java/com/bifos/assistant/context/application/AnswerFormatInstructions.java`, `backend/src/main/java/com/bifos/assistant/proactive/check/application/ProactiveCheckInstructions.java`, `backend/src/main/java/com/bifos/assistant/chat/turn/presentation/ReplyViews.java`

모든 화면이 따뜻한 동반자 팔레트를 쓴다. 라이트는 살구빛 미색 바탕에 진한 살구빛 주색, 다크는 짙은 갈색 바탕에 밝은 살구빛 주색이고, 화면 밝기 설정은 그대로다.
본문 글자는 바탕과 7:1, 그 밖의 글자는 4.5:1 을 넘는다. 마우스를 올린 자리, 고른 줄, 비활성 단추처럼 바탕으로 상태를 보이는 곳은 `accent` 를 쓰고, 답 본문의 링크는 글자색에 늘 밑줄이다.
값과 근거는 [ADR-20261203 / warm-palette](../../../../web/docs/adr/ADR-20261203-warm-palette.md) 가 갖는다.

비서가 묻는 선택 카드는 질문마다 선택지의 모양을 보고 목록 행(설명이 있을 때), 알약 칩(여러 개 고르기와 이모지가 일부일 때), 큰 이모지 타일(모든 선택지에 이모지가 있을 때) 가운데 하나로 그린다. 추천 선택지는 맨 앞에 "추천" 표시와 함께 골라 두고, 고른 선택지는 주색 테두리와 체크 표시로도 구분한다. 질문이 하나이고 하나만 고르는 카드는 누르면 바로 보낸다. 답한 카드는 고른 것만 강조하고 "답했어요" 와 보낸 답을, 답하지 않은 채 답이 저장된 지 하루가 지난 카드는 흐려진 채 "하루가 지나 닫힌 카드예요" 를 보인다([지난 선택 카드](../open-ask-cards/README.md)). 동작과 형식은 [대화](../chat/README.md) 의 선택 카드 절이 갖는다.
승인 카드와 원고 저장 카드, 맡긴 일 그만두기 확인 창은 같은 높이와 폭의 두 단추를 둔다. 왼쪽이 "그만두기", 오른쪽이 동작마다 정한 승인 단추(`approveLabel`)다. 구매 승인 카드는 상품 이름과 예상 합계를 크게 두고 "결제는 직접 해 주세요" 초록 띠를 붙인다. 품질 묶음 `warm-companion` 이 선택 카드 문항을 갖는다.

결제나 지출 내역처럼 가져온 기록을 세고 더하는 답과 아침 브리핑은 결론 문장 뒤에 정리된 결과 블록(`<result>`)을 두고, 화면이 값이 있는 항목 수로 영수증(5개 이하), 접힌 내역(6개 이상), 이모지 줄 목록(값 없음) 가운데 하나로 그린다. 합계와 값은 에이전트가 쓴 글자 그대로이고, 차이 알약은 중립색 화살표다. 어긋난 블록은 원문 코드 블록이다. 답의 마크다운 표는 둥근 카드 안에 그린다. 형식 안내는 모든 실행의 공통 지시가 갖고 기본값의 원본은 `ResultBlockInstructions` 다. 그룹 관리자가 고치면 그 그룹에는 고친 글이 든다([공통 지침](../../admin/shared-instructions/README.md)). 결정은 [ADR-20261203 / result-block](../../../adr/ADR-20261203-result-block.md) 이 갖는다. 품질 묶음 `warm-companion` 이 결제 내역 문항과 비용 계획 문항도 갖는다.

대화 화면의 말풍선과 입력창, 탭 바(PR4)는 구현 전이다. 범위와 인수 조건은 [스펙](spec.md)이, 바꿀 모듈과 형식, 검증 기준은 [설계](design.md)가 갖는다.

화면의 자리(아래 탭 바, 위 막대 한 줄, 기본 대화 하나)는 [기본 대화 하나와 아래 탭 바](../single-chat-ui/README.md) 에 있다.
