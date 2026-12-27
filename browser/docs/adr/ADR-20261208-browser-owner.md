## ADR-20261208 / browser-owner: "내 브라우저" 는 한 번에 한 쪽만 조작하고, 누구 차례인지는 Control Plane 이 정한다

**브라우저의 주인은 비서, 승인한 실행, 사람, 없음 가운데 하나다. Control Plane 이 열린 넘기기 카드와 차례 줄을 읽어 그때그때 정한다.**

### 왜

사용자가 비서에게 GitHub 이슈 등록을 맡긴 동안 원격 화면을 눌렀다. 비서가 쓰던 탭이 닫히거나 다른 화면으로 넘어갔다(2026-12-08).

그때는 비서가 붙잡은 탭만 사람 입력을 막아, 도구 호출 사이와 다른 탭은 열려 있었다.
사람의 잠금과 비서의 차례 줄도 서로를 몰랐다. 사람이 쓰는 동안 시작한 비서 일은 바로 끝났고, 사용자가 다시 말해야 했다.

### 정한 것

- **막는 단위**: 탭이 아니라 브라우저 전체다. 주인이 아니면 어느 탭에도 입력하지 못한다.
- **사람의 차지**: 비서가 입력을 부탁한 넘기기 카드가 열려 있으면 사람이 주인이다. 따로 저장하지 않고 카드의 기록에서 읽는다.
- **사람의 입력**: 원격 화면은 열린 카드로만 연다. 연 화면에서도 사람이 주인일 때만 입력하고, 아니면 보기만 한다.
- **비서와 승인한 실행**: 사용자마다 하나인 [차례 줄](ADR-20261205-browser-turn.md)에 함께 서고, 줄의 맨 앞이 주인이다.
- **사람이 쥔 동안**: 줄은 차례를 주지 않는다. 쓰던 일은 자리를 맡아 두고 새 일은 줄에서 기다린다. 도는 조작은 멈춘다.
- **사람이 마친 뒤**: 맡아 둔 자리, 승인한 실행, 기다리는 일 순서로 차례를 준다.
- **사람이 쥔 동안의 승인**: 승인을 쓰지 않고 `CONNECTOR_BROWSER_HELD` 로 거절한다. 승인 줄은 그대로 남아 다시 승인할 수 있다.
- **읽지 못할 때**: 사람이 쥐었는지 알 수 없으면 쥔 것으로 보고 차례를 주지 않는다.

기다림의 상한, 카드마다의 시간, 거절 까닭은 [브라우저 잠금 흐름](../../../docs/features/browser/browser-lock/flow.md)이 갖는다.
일마다 브라우저를 따로 주는 바뀔 구조는 [일마다 브라우저 스펙](../../../docs/features/browser/browser-per-subtask/spec.md)에 있다.

### 고르지 않은 방법

- **비서가 쥔 탭만 막는다**: 도구 호출 사이의 길이를 알 수 없고, 사람 탭과 비서 탭을 나누는 판정에 틈이 남는다.
- **사람이 쥐었다는 칸을 따로 저장한다**: 카드가 닫히는 길마다 그 칸을 함께 맞춰야 하고, 하나라도 빠지면 브라우저가 잠긴 채 남는다.
- **사람이 쥔 동안 비서 일을 바로 거절한다**: 사람이 마친 뒤 사용자가 같은 일을 다시 말해야 한다.
- **로그인 잠금을 사람의 차지로 본다**: Control Plane 이 저장한 로그인을 스스로 넣을 때도 잠그므로 주인이 사람으로 뒤집힌다.
- **승인한 실행은 줄 밖에서 바로 돈다**: 다른 비서 일이 쓰는 브라우저를 함께 건드린다.
- **주인과 줄을 새 테이블에 둔다**: 비서의 일은 서버가 다시 뜨면 끝나므로 주인도 함께 사라져도 된다.

### 감수하는 점

- 사람과 비서가 서로 다른 탭을 동시에 쓰지 못한다.
- 결제처럼 오래 열리는 카드가 있으면 다른 비서 일이 기다리다 포기한다.
- 줄과 맡아 둔 자리가 메모리에 있어 Control Plane 이 한 대여야 한다. 다시 뜨면 차례를 기다리던 승인은 다시 눌러야 한다.

---

- **status**: `accepted`
- **날짜**: 2026-12-08. 사람이 카드로만 화면을 쓰는 것은 2026-12-25 에 정했다
- **정한 사람**: 사용자([브라우저 잠금 스펙](../../../docs/features/browser/browser-lock/spec.md) 확인)
- **관련 코드**: [`BrowserOwnership`](../../../backend/core/src/main/java/com/bifos/assistant/browser/lock/application/BrowserOwnership.java), [`BrowserHumanCharge`](../../../backend/core/src/main/java/com/bifos/assistant/browser/lock/application/BrowserHumanCharge.java), [`ConnectorApprovalBrowser`](../../../backend/core/src/main/java/com/bifos/assistant/connector/action/application/ConnectorApprovalBrowser.java)
- **관련 문서**: [브라우저 잠금 설계](../../../docs/features/browser/browser-lock/design.md)
- **관련 결정**: 화면을 붙잡는 시간은 [브라우저 화면 하나](ADR-20261210-browser-single-screen.md), 카드를 띄우는 길은 [플러그인의 화면 넘기기](ADR-20261111-connector-handoff.md)
