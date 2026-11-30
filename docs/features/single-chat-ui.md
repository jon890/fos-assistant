# 기본 대화 하나와 아래 탭 바

PC 와 휴대폰 모두 기본 대화 하나로 일을 맡기고, 휴대폰은 아래 탭 바(대화, 사용 사례, 연결, 설정)로 오가는 기능이다. 합의한 변경과 단계는 [스펙](single-chat-ui/spec.md)과 [설계](single-chat-ui/design.md)가 갖고, 이 파일은 지금 동작하는 것만 적는다.

covers: `web/src/components/shell/mobile-top-bar.tsx`, `web/src/components/shell/main-nav.tsx`

## 요구

아직 구현하지 않았다. 지금의 대화 목록과 화면 틀은 [화면 틀과 메뉴 배치](app-shell.md), 대화방은 [에이전트 팀](agent-team.md) 의 「대화방」, 맡긴 일 카드는 [휴대폰의 기본 대화와 맡긴 일 카드](mobile-default-chat.md) 가 갖는다.

바뀔 예정: 가계부 월 목표가 있는 사용자의 아침 브리핑에는 달 중간에 목표의 80% 를 넘은 항목이 한 줄로 들어간다. 판정과 문장은 가계부 플러그인이 갖고, 그 줄은 모델이 고르지 않아도 늘 들어가며 브리핑의 푸시는 늘지 않는다([월말 지출 리뷰 스펙](spending-review/spec.md) DECISION3, DECISION21, [설계](spending-review/design.md) 의 「브리핑의 꼭 넣을 줄」, 사용자 2026-11-30). 아직 구현하지 않았다.
