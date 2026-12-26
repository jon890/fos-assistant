# 플러그인 도구 정책과 승인

상태: 구현됨

covers: `backend/core/src/main/java/com/bifos/assistant/connector/`, `web/src/components/chat/approval-*`, `web/src/components/chat/unknown-acknowledge.tsx`, `web/src/lib/connector-action-acknowledge.ts`, `web/src/components/connector/connector-tools.tsx`, `web/src/lib/connector-action.ts`, `hermes/plugins/dashboard-profile-api/connector_policy.py`, `hermes/plugins/fos-ctx/connector_policy.py`

플러그인 도구 호출을 위험도와 정책으로 판정하고, 승인이 필요한 호출(금융 주문, 구매, Control Plane 동작)을 사용자가 승인 카드에서 승인하는 기능이다.
연결을 붙인 에이전트의 플러그인 도구 호출은 그 profile 의 `fos-ctx` hook 이 Control Plane 에 묻고 판정을 받은 뒤에만 나간다. 사람이 연 대화의 일반 쓰기는 `DESTRUCTIVE` 까지 승인 카드 없이 실행하고 작업 기록에 남긴다. `FINANCIAL` 과 `PURCHASE` 의 직접 호출은 거절하고 준비 도구와 승인 카드로만 연다.
판정, 승인 줄, 금융 실행의 저장과 검증, 읽은 데이터의 흐름, 승인 카드 화면의 실제 흐름과 규칙은 [흐름 문서](flow.md) 가 그림과 함께 갖는다. 요구와 결정은 [스펙](spec.md) 이 갖는다.

처음 볼 곳은 이렇다.

- 판정: `ToolPolicyDecision.decide`, 판정 API 는 `ConnectorPolicyController`, 서비스는 `ConnectorPolicyService`
- hook: `hermes/plugins/fos-ctx/connector_policy.py`, 대시보드 쪽 정책 읽기는 `hermes/plugins/dashboard-profile-api/connector_policy.py`
- 승인 줄과 실행: `ConnectorActionService`, `ConnectorActionApproval`, `ConnectorActionLifecycle`
- 금융 준비: `ConnectorFinancialIntake`
- 승인 카드 화면: `web/src/components/chat/approval-list.tsx`, 도구 목록의 정책 표시는 `web/src/components/connector/connector-tools.tsx`
- 결정: [ADR-049](../../../../connectors/docs/adr/ADR-049-커넥터-도구-호출은-profile-plugin-의-hook-이-control-plane-에-물어-판정한다.md)(hook 이 Control Plane 에 묻는다), [ADR-050](../../../../backend/docs/adr/ADR-050-커넥터-쓰기는-control-plane-이-승인-줄을-저장하고-승인한-인자로-한-번만-실행한다.md)(승인 줄을 저장하고 승인한 인자로 한 번만 실행한다)
- 여러 기능을 거치는 여정은 [맡긴 일이 끝나기까지](../../../flows/delegated-work.md) 가 한 장으로 보인다.

## 정한 규칙

| 규칙 | 까닭 | 정한 날 |
| --- | --- | --- |
| 데이터를 계정 밖의 사람에게 보내는 도구는 `outbound: true` 와 `grant: false` 를 선언한다 | 어느 도구가 밖으로 보내는지는 만든 사람만 안다. 읽은 글에 속은 모델이 내용을 내보내는 일을 가려내야 한다 | 2026-10-02 |
| 그 선언이 있는 도구는 승인 없이 계속 쓰는 허락을 줄 수 없고, 남은 옛 허락은 거둔다 | 선언이 나중에 바뀌어도 사용자가 잊은 허락이 되살아나지 않는다 | 2026-10-02 |
| 일반 보내기는 카드로 묻지 않고 실행하며 작업 기록에 "보내기" 로 남긴다 | 사람이 승인하는 것은 돈이 나가는 동작뿐이다([돈만 승인받는 결정](../../../adr/ADR-20261203-money-only-approval.md)) | 2026-12-03 |
| 상시 허락을 닫은 도구가 승인 카드로 올 때 가려진 인자가 있으면 승인할 수 없다 | 사람이 읽지 못한 글을 승인하게 하지 않는다 | 2026-10-02 |
| 플러그인이 `identifiers` 로 선언한 인자는 길고 복잡해도 값을 보인다 | 긴 메일 필터 번호가 비밀값처럼 가려져 사용자가 승인할 수 없었다 | 2026-10-06 |
| 식별자로 선언해도 알려진 비밀 접두사가 있거나 식별자 모양이 아니면 가린다 | 모델이 그 칸에 진짜 비밀이나 본문을 넣을 수 있다 | 2026-10-06 |

선언의 정확한 모양은 [플러그인 만들기](../../../../connectors/README.md#도구-정책) 가 갖는다.

- **사람이 연 대화에서만 써야 하는 도구는 플러그인이 `attended_only` 로 선언한다.** 예약 작업과 먼저 살펴보기가 사람 없이 같은 화면을 되풀이해 열지 않게 하기 위해서다. (2026-11-10)
- **사람이 있는 실행인지는 Control Plane 이 판정한다.** turn 을 열 때 실행 줄의 `agent_execution.unattended` 에 적고 바꾸지 않는다. 플러그인은 실행의 종류를 알 길이 없기 때문이다. (2026-11-10)
- **읽지 못한 `attended_only` 는 참으로 본다.** 모르는 채로 열지 않기 위해서다. (2026-11-10)
- **금융 주문과 구매는 한 건씩 승인한다.** 묶어서 보이거나 「모두 승인」 에 넣지 않는다. 한꺼번에 승인하면 건마다 계좌와 금액을 보지 않고 누를 수 있기 때문이다. (2026-10-06)
- **「모두 승인」 은 화면이 한 건씩 차례로 보낸다.** 한 건이라도 실패하거나 결과를 모르면 거기서 멈춘다. 결과를 모르는 일 뒤에 같은 동작을 이어 보내지 않기 위해서다. (2026-10-06)
- **「모두 승인」 은 펼친 묶음의 모든 건이 일반 쓰기이고 가려진 인자가 없을 때만 보인다.** 보지 않은 내용을 승인하지 않게 하기 위해서다. 일반 쓰기는 이제 승인 카드를 만들지 않으므로 전에 만든 카드에만 해당한다. (2026-10-06)
- **한 번 허락하고 계속 실행하는 상시 허락과 대화 허락은 두지 않는다.** 일반 쓰기는 묻지 않고, 돈이 나가는 일은 매번 묻기 때문이다. 까닭은 [돈이 나가는 일만 승인받는 결정](../../../adr/ADR-20261203-money-only-approval.md) 이 갖는다. (사용자 결정 2026-12-03)

도구 호출을 판정하는 코드는 `ToolPolicyDecision`, 「모두 승인」 의 조건은 `web/src/lib/connector-action.ts` 의 `bulkApprovable` 이다.
