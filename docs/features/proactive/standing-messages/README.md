# 정해 둔 메시지를 확인 없이 보내기

상태: 설계까지

covers: `docs/features/proactive/standing-messages/spec.md`, `docs/features/proactive/standing-messages/flow.md`, `docs/features/proactive/standing-messages/design.md`

받는 사람과 내용의 종류를 미리 정해 두면, 다음부터 그 메시지는 확인 카드 없이 바로 보내고 무엇을 보냈는지 알리는 기능이다. 아직 구현하지 않았다.
예를 들어 "퇴근한다고 하면 배우자에게 도착 예정 시간을 보내 줘" 라고 정해 두면, "나 퇴근해" 라고 말할 때 바로 보낸다.

지금 쓸 수 있는 도구는 Gmail 의 새 메일 보내기 하나다. 문자와 메신저를 보내는 도구는 없다.

- 요구와 정한 규칙, 사용자가 정할 것: [스펙](spec.md)
- 지금 흐름과 바꿀 흐름의 그림, 보내는 도구의 사실, 실제 모델로 확인할 칸: [흐름](flow.md)
- 저장, 판정과 PR 순서: [설계](design.md)
- 도구 호출의 판정과 승인 카드: [플러그인 도구 정책과 승인](../../connectors/connector-policy/README.md)
- 끝난 일 뒤의 행동을 기억하는 비슷한 기능: [이어서 하던 행동 제안](../next-step-habit/README.md). 그 기능의 습관은 다른 사람에게 보내는 일을 언제나 묻는다
