/**
 * 연결 화면 서비스 카드의 예시다(task-catalog design 「연결 화면의 예시(PR8)」). 연결 목록 계약에 템플릿 목록이 없어 템플릿 묶음 API
 * (`GET /api/use-cases`)의 두 묶음에서 서비스마다 고른다. Node 테스트가 읽는 런타임 모듈이라 런타임 import 를 두지 않는다(rule-59).
 */
import type { TemplateAction, UseCaseCard, UseCases } from "@/lib/use-cases";

/** 카드에 처음 보이는 예시 수다. 넷째부터는 「모두 보기」 로 편다(task-catalog spec DECISION46) */
export const EXAMPLES_SHOWN = 3;

/** 예시 하나다. `available` 은 그 템플릿이 지금 맡길 수 있는 묶음에 있는지다 */
export type ConnectorExample = { card: UseCaseCard; available: boolean };

/**
 * 서비스 번호마다 예시를 묶는다. 위 묶음을 먼저, 아래 묶음을 뒤에 두고 묶음 안은 응답 순서(선언 순서)를 지킨다.
 * 플러그인이 필요 없는 템플릿은 어느 서비스에도 들지 않는다.
 */
export function examplesByConnector(
  cases: UseCases,
): Map<string, ConnectorExample[]> {
  const grouped = new Map<string, ConnectorExample[]>();
  const add = (card: UseCaseCard, available: boolean) => {
    if (card.connectorId === null) return;
    const list = grouped.get(card.connectorId) ?? [];
    list.push({ card, available });
    grouped.set(card.connectorId, list);
  };
  for (const card of cases.available) add(card, true);
  for (const card of cases.connectable) add(card, false);
  return grouped;
}

/** 지금 연결할 수 없는 서비스(관리자가 막았거나 쓸 수 없음)의 카드에는 예시가 없다(task-catalog spec DECISION55) */
export function examplesFor(
  grouped: Map<string, ConnectorExample[]> | null,
  connector: { id: string; available: boolean },
): ConnectorExample[] {
  if (grouped === null || !connector.available) return [];
  return grouped.get(connector.id) ?? [];
}

/** 예시 묶음의 머리 글이다(task-catalog spec DECISION55) */
export function examplesHeading(myStatus: string): string {
  return myStatus === "DISCONNECTED"
    ? "연결하면 할 수 있는 일"
    : "이 연결로 할 수 있는 일";
}

/**
 * 상세 창의 단추다(task-catalog spec DECISION55). 지금 맡길 수 있으면 「시작하기」, 연결하지 않았으면 「연결하기」, 연결했지만 아직 맡길 수
 * 없으면(준비 중, 반영 실패, 재시작 대기) 단추 없이 안내 한 줄이다. 템플릿 묶음은 화면을 연 때의 값이라, 위 묶음에 있어도 지금 연결 상태가
 * 「연결됨」 이 아니면 시작하지 않는다(끊은 뒤나 끊기가 멈춘 뒤).
 */
export function exampleAction(
  example: ConnectorExample,
  myStatus: string,
): TemplateAction {
  if (myStatus === "DISCONNECTED") return "connect";
  return example.available && myStatus === "READY" ? "start" : "wait";
}
