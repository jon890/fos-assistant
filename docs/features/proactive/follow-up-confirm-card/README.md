# 바깥 글을 읽은 대화의 할 일 끝내기 확인 카드

상태: 구현됨

covers: `docs/features/proactive/follow-up-confirm-card/spec.md`, `docs/features/proactive/follow-up-confirm-card/design.md`

메일이나 웹 글을 읽은 대화에서 사용자가 할 일을 끝내 달라고 하면, 에이전트가 바로 끝내지 않고 대화에 확인 카드를 남겨 사용자가 한 번 눌러 끝내게 하는 기능이다. 요구와 결정은 [스펙](spec.md) 이, 저장 자리와 API, 도구 결과, PR 나눔은 [설계](design.md) 가, 끝내기 도구부터 카드를 누른 뒤까지의 흐름은 [흐름](flow.md) 이 갖는다. 카드의 저장과 API, 대화의 카드 화면, 끝내기 도구의 카드 연결, 할 일 판정의 바깥 글 범위가 모두 구현됐다. 배포 뒤 확인은 품질 묶음 `follow-up-confirm-card` 가 맡는다.

이 기능은 `proactive` 영역에 둔다. 할 일의 상태와 제안 카드는 같은 영역의 [지금 화면과 알림, 할 일](../attention/README.md) 기능이 갖는다. 바꾸는 규칙은 [서비스 개념 스펙](../../agent/service-concepts/spec.md) 에 있지만, 그 스펙은 여러 서비스 개념을 함께 갖는 스펙이라 할 일 쪽에 둔다.
