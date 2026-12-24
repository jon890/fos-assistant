# 맞춤 제안 카드

상태: 스펙만

covers: `docs/features/proactive/custom-suggestion/spec.md`, `docs/features/proactive/custom-suggestion/design.md`

"추천" 탭의 비서의 제안이 사용자의 기억과 지난 대화, 지금 하는 일을 함께 보고 그날 맡길 만한 일을 고르게 하는 기능이다. 참고할 개인 내용이 적은 날에는 날짜와 공개 정보로 고른다.
흐름 그림은 [흐름](flow.md), 요구와 결정은 [스펙](spec.md), 구조와 PR 나눔은 [설계](design.md) 가 갖는다. 본 기록과 "이런 건 빼 줘" 단추(PR 2, 3)는 구현했고, 고르는 재료와 지시(PR 1)는 아직이다.

지금 도는 비서의 제안은 [맡길 일 목록](../../agent/task-catalog/README.md) 이 갖는다. 이 기능은 그 제안을 고르는 재료와 판단을 바꾼다.
