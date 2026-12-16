/**
 * 맡긴 줄과 결과 도착 줄, 승인 카드의 이름표 값이다(docs/features/agent/agent-team/design.md 의 「PR2 협업 보이기」).
 */
import type { components } from "@/lib/contracts/generated/control-plane";
import type { AgentIdentity } from "@/components/agent/agent-badge";
import { agentLabel } from "../../packages/shared/src/lib/format.ts";
import { withParticle } from "./korean-particle.ts";

/**
 * 이름표 한 벌이다. `AgentLabel` 을 그대로 받는다. 지운 에이전트는 네 칸이 모두 null 이다.
 */
export type AgentLabel = components["schemas"]["AgentLabelView"];

/** 대화의 turn 이 바로 맡긴 위임 하나다. `DelegationLine` 을 그대로 받는다 */
export type DelegationLine = components["schemas"]["DelegationLine"];

const STATUS_LABEL: Record<DelegationLine["status"], string> = {
  RUNNING: "진행 중",
  WAITING: "확인 필요",
  BROWSER_WAIT: "브라우저 대기",
  TIMED_OUT: "시간 지남",
  SUCCEEDED: "끝남",
  FAILED: "실패",
  CANCELLED: "멈춤",
};

/** 맡긴 줄의 상태 글이다 */
export function delegationStatusLabel(
  status: DelegationLine["status"],
): string {
  return STATUS_LABEL[status] ?? status;
}

/** 이름표 부품에 넘길 값이다. 지운 에이전트는 「지운 에이전트」 와 회색이다 */
export function labelIdentity(
  label: AgentLabel | null | undefined,
): AgentIdentity {
  if (!label || label.name === null)
    return { name: agentLabel(null), code: null };
  return {
    name: label.name,
    code: label.code,
    icon: label.icon,
    color: label.color,
  };
}

/** 맡긴 일 카드의 머리 글이다. 대화의 카드와 「할 일」 화면의 완료한 일 줄이 같은 글을 쓴다 */
export function taskHeadText(label: AgentLabel | null | undefined): string {
  return `${labelIdentity(label).name}에게 맡긴 일`;
}

/** 결과 도착 줄 한 줄의 글이다. 「쇼핑 담당이 끝냈어요」 */
export function resultArrivalText(line: DelegationLine): string {
  const name = withParticle(labelIdentity(line.agent).name, "이", "가");
  return line.status === "FAILED"
    ? `${name} 하지 못했어요`
    : `${name} 끝냈어요`;
}

/** 승인 카드의 요청한 에이전트 글이다. 「쇼핑 담당이 요청」 */
export function requestedByText(label: AgentLabel): string {
  return `${withParticle(labelIdentity(label).name, "이", "가")} 요청`;
}

/**
 * 이력의 맡긴 줄과 사건으로 받은 줄을 합친다. 하위 작업을 다시 실행했으면 더 최근 실행의 상태를 같은 줄에 둔다.
 * 같은 실행 안에서는 늦게 온 진행 중이 멈추거나 끝난 줄을 덮지 않는다. 줄 번호순이다.
 */
export function mergeDelegations(
  saved: DelegationLine[] | undefined,
  live: DelegationLine[],
  parentExecutionId: number | null | undefined,
): DelegationLine[] {
  if (parentExecutionId === null || parentExecutionId === undefined)
    return saved ?? [];
  const merged = new Map<number, DelegationLine>();
  for (const line of saved ?? []) merged.set(line.executionId, line);
  for (const line of live) {
    if (line.parentExecutionId !== parentExecutionId) continue;
    const known = merged.get(line.executionId);
    if (acceptStatus(known, line, false)) merged.set(line.executionId, line);
  }
  return [...merged.values()].sort((a, b) => a.executionId - b.executionId);
}

/** 사건으로 받은 상태를 맡긴 줄에 넣는다. */
export function receiveDelegation(
  previous: DelegationLine[],
  next: DelegationLine,
): DelegationLine[] {
  const known = previous.find((line) => line.executionId === next.executionId);
  if (!acceptStatus(known, next, true)) return previous;
  return [
    ...previous.filter((line) => line.executionId !== next.executionId),
    next,
  ];
}

function ended(status: DelegationLine["status"]): boolean {
  return (
    status === "SUCCEEDED" || status === "FAILED" || status === "CANCELLED"
  );
}

function acceptStatus(
  known: DelegationLine | undefined,
  next: DelegationLine,
  fromEvents: boolean,
): boolean {
  if (!known) return true;
  const knownRun = known.statusExecutionId ?? known.executionId;
  const nextRun = next.statusExecutionId ?? next.executionId;
  if (knownRun !== nextRun) return nextRun > knownRun;
  if (ended(known.status)) return false;
  if (known.status === "RUNNING" || ended(next.status)) return true;
  return fromEvents && next.status !== "RUNNING";
}
