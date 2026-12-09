# 바깥 글을 읽은 대화의 할 일 끝내기 확인 카드

상태: 일부 구현

covers: `docs/features/proactive/follow-up-confirm-card/spec.md`, `docs/features/proactive/follow-up-confirm-card/design.md`

메일이나 웹 글을 읽은 대화에서 사용자가 할 일을 끝내 달라고 하면, 에이전트가 바로 끝내지 않고 대화에 확인 카드를 남겨 사용자가 한 번 눌러 끝내게 하는 기능이다. 요구와 결정은 [스펙](spec.md) 이, 저장 자리와 API, PR 나눔은 [설계](design.md) 가 갖는다. 지금은 카드의 저장과 목록, 그대로 둠 API(PR1)와 대화에 카드를 그리는 화면(PR2)이 있다. 끝내기 도구의 카드 연결은 아직 없어 카드가 생기지 않는다.

이 기능은 `proactive` 영역에 둔다. 할 일의 상태와 제안 카드는 같은 영역의 [지금 화면과 알림, 할 일](../attention/README.md) 기능이 갖는다. 바꾸는 규칙은 [서비스 개념 스펙](../../agent/service-concepts/spec.md) 에 있지만, 그 스펙은 여러 서비스 개념을 함께 갖는 스펙이라 할 일 쪽에 둔다.
