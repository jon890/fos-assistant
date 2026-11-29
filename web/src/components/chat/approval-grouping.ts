import type { ConnectorAction } from "@/lib/connector-action";

/**
 * 기다리는 줄은 같은 플러그인의 같은 도구끼리 묶는다. 묶음의 자리는 그 도구가 처음 나온 자리다.
 * 실행 중이거나 결과를 모르는 줄과 도구 이름이 없는 줄, 원고 저장 줄과 금융 줄은 한 장씩 둔다. 이름 없는 줄을 제목으로 묶으면 다른 도구가
 * 한 묶음에 섞일 수 있다.
 */
export function grouped(
  actions: ConnectorAction[],
): { key: string; actions: ConnectorAction[] }[] {
  const groups = new Map<string, ConnectorAction[]>();
  const order: { key: string; actions: ConnectorAction[] }[] = [];
  for (const action of actions) {
    if (
      action.status !== "PENDING" ||
      action.toolName === null ||
      action.contentDraft ||
      action.financial != null ||
      action.limitChange != null ||
      action.risk === "FINANCIAL" ||
      action.risk === "PURCHASE"
    ) {
      order.push({ key: action.actionId, actions: [action] });
      continue;
    }
    const key = `${action.connectorId}\u0000${action.toolName}`;
    const group = groups.get(key);
    if (group) {
      group.push(action);
      continue;
    }
    const created = [action];
    groups.set(key, created);
    order.push({ key, actions: created });
  }
  return order;
}
