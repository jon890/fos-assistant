# 플러그인 도구 정책과 승인

상태: 구현됨

covers: `backend/core/src/main/java/com/bifos/assistant/connector/`, `web/src/components/chat/approval-*`, `web/src/components/chat/unknown-acknowledge.tsx`, `web/src/lib/connector-action-acknowledge.ts`, `web/src/components/connector/connector-tools.tsx`, `web/src/lib/connector-action.ts`, `hermes/plugins/dashboard-profile-api/connector_policy.py`, `hermes/plugins/fos-ctx/connector_policy.py`

플러그인 도구 호출을 위험도와 정책으로 판정하고, 승인이 필요한 호출(금융 주문, 구매, Control Plane 동작)을 사용자가 승인 카드에서 승인하는 기능이다.
연결을 붙인 에이전트의 플러그인 도구 호출은 그 profile 의 `fos-ctx` hook 이 Control Plane 에 묻고 판정을 받은 뒤에만 나간다. 일반 쓰기는 승인 카드 없이 실행하고, `DESTRUCTIVE` 와 `FINANCIAL`, `PURCHASE` 의 직접 호출은 거절하며 금융과 구매는 준비 도구와 승인 카드로만 연다.
바뀔 예정: 사람에게 보내는 메일은 미리 정해 둔 것만 바로 보내고 나머지는 승인 카드로 확인받는다. 아직 구현하지 않았고 사용자 확인 전이다([정해 둔 메시지를 확인 없이 보내기](../../proactive/standing-messages/README.md)).
판정, 승인 줄, 금융 실행의 저장과 검증, 읽은 데이터의 흐름, 승인 카드 화면의 실제 흐름과 규칙은 [흐름 문서](flow.md) 가 그림과 함께 갖는다. 요구와 결정은 [스펙](spec.md) 이 갖는다.

처음 볼 곳은 이렇다.

- 판정: `ToolPolicyDecision.decide`, 판정 API 는 `ConnectorPolicyController`, 서비스는 `ConnectorPolicyService`
- hook: `hermes/plugins/fos-ctx/connector_policy.py`, 대시보드 쪽 정책 읽기는 `hermes/plugins/dashboard-profile-api/connector_policy.py`
- 승인 줄과 실행: `ConnectorActionService`, `ConnectorActionApproval`, `ConnectorActionLifecycle`
- 금융 준비: `ConnectorFinancialIntake`
- 승인 카드 화면: `web/src/components/chat/approval-list.tsx`, 도구 목록의 정책 표시는 `web/src/components/connector/connector-tools.tsx`
- 결정: [ADR-049](../../../../backend/docs/adr/ADR-049-커넥터-도구-호출은-profile-plugin-의-hook-이-control-plane-에-물어-판정한다.md)(hook 이 Control Plane 에 묻는다), [ADR-050](../../../../backend/docs/adr/ADR-050-커넥터-쓰기는-control-plane-이-승인-줄을-저장하고-승인한-인자로-한-번만-실행한다.md)(승인 줄을 저장하고 승인한 인자로 한 번만 실행한다)
- 여러 기능을 거치는 여정은 [맡긴 일이 끝나기까지](../../../flows/delegated-work.md) 가 한 장으로 보인다.
