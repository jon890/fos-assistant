# 따뜻한 동반자 화면

상태: 설계까지

covers: `web/src/app/globals.css`, `web/src/components/chat/ask-card.tsx`, `web/src/components/chat/approval-card.tsx`

휴대폰에서 대화가 먼저 보이도록 색과 모양을 바꾸고, 선택 카드와 정리된 결과, 승인 단추를 고르기 쉽게 다시 그리는 기능은 구현 전이다. 범위와 인수 조건은 [스펙](spec.md)이, 바꿀 모듈과 형식, 검증 기준은 [설계](design.md)가 갖는다.

화면의 자리(아래 탭 바, 위 막대 한 줄, 기본 대화 하나)는 [기본 대화 하나와 아래 탭 바](../single-chat-ui/README.md) 에 있다.
