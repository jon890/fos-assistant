import { formatDuration } from "./format.ts";

/**
 * 답 중 글 판단 실행의 `INTENT_JUDGED` 사건을 관리자 실행 트리의 한 줄로 바꾼다(mid-turn-message 설계 「판단 기록」).
 *
 * <p>`detail` 은 서버가 적은 JSON 이고 사용자 글은 없다. 모양이 다르거나 읽지 못하면 원문 없이 「판단 기록을 읽지 못함」 이다.
 * 실패 사유 코드는 관리자 화면이라 그대로 붙인다.
 */

const INTENT: Record<string, string> = {
  steer: "방향 바꾸기",
  new: "새 요청",
  stop: "중지",
};

const TARGET: Record<string, string> = {
  answer: "지금 답",
  work: "맡긴 일",
};

const APPLIED: Record<string, string> = {
  STEER: "지금 답에 넣음",
  LATER: "답이 끝나면 함",
  STOP_ANSWER: "지금 답을 멈춤",
  STOP_WORK: "맡긴 일을 멈춤",
  CARRY: "다음 차례로 넘김",
  ALREADY_DONE: "이미 답이 끝남",
};

type Judged = {
  intent?: unknown;
  ambiguous?: unknown;
  target?: unknown;
  followUp?: unknown;
  applied?: unknown;
  failure?: unknown;
  elapsedMs?: unknown;
};

function text(value: unknown): string | null {
  return typeof value === "string" && value.length > 0 ? value : null;
}

export function intentJudgmentLine(detail: string | null): string {
  let judged: Judged;
  try {
    const parsed: unknown = detail ? JSON.parse(detail) : null;
    if (parsed === null || typeof parsed !== "object")
      return "판단 기록을 읽지 못함";
    judged = parsed as Judged;
  } catch {
    return "판단 기록을 읽지 못함";
  }
  const failure = text(judged.failure);
  const intent = text(judged.intent);
  let what: string;
  if (failure && !intent) what = `판단 실패(${failure})`;
  else {
    const name = (intent && INTENT[intent]) ?? intent ?? "알 수 없음";
    const target = text(judged.target);
    const targetName = target ? (TARGET[target] ?? target) : null;
    what =
      intent === "stop" && targetName
        ? `${name}(${targetName}${judged.followUp === true ? ", 이어서 할 요청 있음" : ""})`
        : name;
    if (judged.ambiguous === true) what += ", 애매함";
    if (failure) what += `, ${failure}`;
  }
  const applied = text(judged.applied);
  const done = applied ? (APPLIED[applied] ?? applied) : "반영하지 않음";
  const elapsed =
    typeof judged.elapsedMs === "number"
      ? ` · ${formatDuration(judged.elapsedMs)}`
      : "";
  return `판단: ${what}, ${done}${elapsed}`;
}

/** 답 중 글 판단 실행 노드인지 본다. 판단 결과 사건이 있는 노드다 */
export function isIntentJudgeNode(node: {
  events: readonly { eventType: string }[];
}): boolean {
  return node.events.some((event) => event.eventType === "INTENT_JUDGED");
}

/**
 * 판단 결과를 아직 적지 않은 판단 실행으로 보이는 노드다. 서버는 판단 실행 줄을 먼저 만들고 끝날 때 결과를 적으므로, 판단하는 몇 초 동안은
 * 에이전트도 사건도 없는 자식으로 보인다. 사용자 화면은 이 노드를 「지운 에이전트」 로 그리지 않고 숨긴다
 */
export function isUnrecordedAgentlessChild(node: {
  agentCode: string | null;
  agentName: string | null;
  events: readonly unknown[];
  children: readonly unknown[];
}): boolean {
  return (
    node.agentCode === null &&
    node.agentName === null &&
    node.events.length === 0 &&
    node.children.length === 0
  );
}
