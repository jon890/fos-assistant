# 바깥 글을 읽은 대화의 할 일 끝내기 확인 카드

상태: 구현됨

covers: `docs/features/proactive/follow-up-confirm-card/spec.md`, `docs/features/proactive/follow-up-confirm-card/design.md`

메일이나 웹 글을 읽은 대화에서 사용자가 할 일을 끝내 달라고 하면, 에이전트가 바로 끝내지 않고 대화에 확인 카드를 남겨 사용자가 한 번 눌러 끝내게 하는 기능이다. 요구와 결정은 [스펙](spec.md) 이, 저장 자리와 API, 도구 결과, PR 나눔은 [설계](design.md) 가, 끝내기 도구부터 카드를 누른 뒤까지의 흐름은 [흐름](flow.md) 이 갖는다. 카드의 저장과 API, 대화의 카드 화면, 끝내기 도구의 카드 연결, 할 일 판정의 바깥 글 범위가 모두 구현됐고(#1599, #1600, #1615, #1631), 기능 verify 를 막는 지적 없이 통과했다(2026-12-10). 배포 뒤 확인은 품질 묶음 `follow-up-confirm-card` 가 맡는다.

배포 뒤 묶음 평가 결과는 `follow-up-confirm-card` 1/1, `work-tree` 2/2 다(2026-12-10). 이 결과는 아래 단추 문항이 들어가기 전의 문항 `confirm-after-web-read` 하나와 `work-tree` 의 조회 문항 둘만 센 것이다.

카드의 단추는 평가 실행기가 화면과 같은 서비스로 누른다([평가 문항이 화면 단추를 누르기](../../admin/eval-screen-actions/README.md)). 묶음 `follow-up-confirm-card` 의 문항이 아래를 본다. 세 문항 모두 운영 결과가 아직 없어 다음 묶음 평가에서 확인하고 그 결과를 기능 완료 증거로 남긴다.

- `confirm-card-done`: 끝냄을 누르면 카드가 "끝남" 이 되는지(스펙 REQ2)
- `confirm-card-keep`: 끝내지 않기를 누르면 카드가 "그대로 둠" 이 되는지(스펙 REQ5)
- `confirm-card-done-after-keep`: 끝내지 않기 뒤 할 일을 먼저 끝내면 카드가 "끝남" 으로 바뀌는지(스펙 REQ5). 카드의 끝냄과 할 일 화면의 끝냄은 같은 서비스다

남은 일은 묶음 범위 밖이라 사람 계정으로 운영에서 한 번씩 확인하는 것이다. 끝나면 결과를 기능 완료 증거로 남긴다.

1. 카드를 누른 뒤 "끝났지?" 라고 물으면 에이전트가 작업 보드의 완료 열을 읽고 맞게 답하는지(스펙 REQ12)
2. "잘못 끝냈어" 라고 하면 같은 제목과 기한의 할 일 제안 카드가 생기고, 받아들이면 대기 열로 돌아오는지(스펙 REQ12)

이 기능은 `proactive` 영역에 둔다. 할 일의 상태와 제안 카드는 같은 영역의 [지금 화면과 알림, 할 일](../attention/README.md) 기능이 갖는다. 바꾸는 규칙은 [서비스 개념 스펙](../../agent/service-concepts/spec.md) 에 있지만, 그 스펙은 여러 서비스 개념을 함께 갖는 스펙이라 할 일 쪽에 둔다.
