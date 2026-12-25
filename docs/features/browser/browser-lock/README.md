# 브라우저 잠금: 비서와 사람 가운데 한쪽만 조작

상태: 종료

covers: `docs/features/browser/browser-lock/spec.md`

사용자마다 하나이던 브라우저를 비서와 사람이 번갈아 쓰게 하던 기능이다. 2026-12-24 에 [일마다 브라우저](../browser-per-subtask/README.md)가 대신했다. "직접 할게요" 와 "돌려주기", 맡아 둔 자리는 없어졌다.

지금 동작은 [일마다 브라우저 흐름](../browser-per-subtask/flow.md)에 있다. [스펙](spec.md)과 [설계](design.md)는 지난 결정의 기록으로 남긴다.

## 남은 운영 확인

- 품질 묶음 `browser-lock` 이 잠금 동작을 본다. 평가 실행기가 화면과 같은 서비스로 단추를 누른다([평가 문항이 화면 단추를 누르기](../../admin/eval-screen-actions/README.md)).
  - `handoff-finish-closes-card`: 부탁 카드를 "다 했어요" 로 마치면 카드가 닫히는지 본다.
  - 배포 뒤 묶음을 한 번 돌려 `handoff-finish-closes-card` 를 다시 확인한다.
- 뒤에 선 일의 차례 기다림과 포기는 자동 테스트(`BrowserTurnsTest`, `BrowserTurnRequestsTest`)로 확인한다. 묶음 문항으로 두지 않는 까닭은 [평가 문항이 화면 단추를 누르기 설계](../../admin/eval-screen-actions/design.md) 의 "기능 묶음과 README" 가 갖는다.
