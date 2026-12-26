# 브라우저 잠금: 비서와 사람 가운데 한쪽만 조작

상태: 구현됨

covers: `docs/features/browser/browser-lock/spec.md`

"내 브라우저" 를 비서와 사람 가운데 한쪽만 조작하게 하는 기능이다. 비서는 답 하나에 탭 하나만 쓰고, 일하는 동안 사람의 원격 입력은 들어가지 않으며, 사람은 비서가 입력을 부탁한 열린 카드로만 화면을 쓰고, 카드를 마치면 비서가 이어 간다. 사람이 브라우저를 가져가고 돌려주던 "직접 할게요" 와 "돌려주기" 는 2026-12-25 에 없앴다([일마다 브라우저 스펙](../browser-per-subtask/spec.md) DECISION5).
요구와 결정은 [스펙](spec.md) 이, 구현 구조와 PR 나눔은 [설계](design.md) 가, 지금 동작의 흐름은 [흐름 문서](flow.md) 가 갖는다. 탭 부분(일 하나에 탭 하나, 일이 끝나면 탭 닫기, 열어 둔 탭 카드)은 구현하지 않고 브라우저 화면 하나 스펙이 대신한다.

사람 차례와 에이전트가 쥔 탭은 [사용자 브라우저 흐름](../user-browser/flow.md) 이, 비서가 브라우저를 쓰는 차례 줄은 [큰 작업 카드 흐름](../../agent/multi-task-card/flow.md#브라우저-차례) 이 갖는다.

브라우저를 썼던 일이 승인이나 질문에서 멈추면 화면을 붙잡는다. 뒤에 선 일은 확인을 5분까지 기다린다. 붙잡힌 지 30분이 지나고 기다리는 일이 있으며 사람이 원격 화면을 보고 있지 않으면 화면을 넘긴다. [브라우저 화면 하나 흐름](../browser-single-screen/flow.md)

## 남은 운영 확인

- 품질 묶음 `browser-lock` 이 잠금 동작을 본다. 평가 실행기가 화면과 같은 서비스로 단추를 누른다([평가 문항이 화면 단추를 누르기](../../admin/eval-screen-actions/README.md)).
  - `handoff-finish-closes-card`: 부탁 카드를 "다 했어요" 로 마치면 카드가 닫히는지 본다.
  - 배포 뒤 묶음을 한 번 돌려 `handoff-finish-closes-card` 를 다시 확인한다.
- 뒤에 선 일의 차례 기다림과 포기는 자동 테스트(`BrowserTurnsTest`, `BrowserTurnRequestsTest`)로 확인한다. 묶음 문항으로 두지 않는 까닭은 [평가 문항이 화면 단추를 누르기 설계](../../admin/eval-screen-actions/design.md) 의 "기능 묶음과 README" 가 갖는다.
