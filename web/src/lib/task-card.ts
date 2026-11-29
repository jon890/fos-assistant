/**
 * 대화의 맡긴 일 카드 값이다. 상태 모델은 `docs/features/mobile-default-chat/design.md` 의 「맡긴 일 카드의 상태 모델」 이 갖는다.
 * Node 테스트가 읽는 런타임 모듈이라 상대 import 를 쓴다(rule-59).
 */
import type { AgentLabel } from "./delegation.ts";

export type TaskCardState =
  "NEEDS_ACTION" | "RUNNING" | "SUCCEEDED" | "FAILED" | "STOPPED";

const STATES: readonly TaskCardState[] = [
  "NEEDS_ACTION",
  "RUNNING",
  "SUCCEEDED",
  "FAILED",
  "STOPPED",
];

/** 맡긴 일 카드 하나다. `TaskCardView` 를 그대로 받는다 */
export type TaskCard = {
  /** 카드의 기준 실행 번호다. 화면 안의 자리 표시에 쓴다 */
  taskId: number;
  /** 이 번호의 답 아래에 카드를 그린다 */
  answerExecutionId: number;
  state: TaskCardState;
  agent: AgentLabel | null;
  startedAt: string;
  handoffIds: string[];
  approvalIds: string[];
  resultMessageId: number | null;
  resultExecutionId: number | null;
};

export type TaskCards = {
  cards: TaskCard[];
  /** 아직 카드가 아닌 맡김이 카드가 될 가장 이른 시각이다. 화면이 이때 다시 읽는다 */
  recheckAt: string | null;
};

/** 「맡긴 일 N건」 에 세는 카드인가. 끝난 카드는 한 줄로 접혀 수에서 빠진다(spec DECISION5) */
export function taskActive(card: TaskCard): boolean {
  return card.state === "NEEDS_ACTION" || card.state === "RUNNING";
}

/** 카드 맨 위 한 줄의 상태 글이다 */
export function taskStateText(state: TaskCardState): string {
  switch (state) {
    case "NEEDS_ACTION":
      return "확인 필요";
    case "RUNNING":
      return "진행 중";
    case "SUCCEEDED":
      return "끝났어요";
    case "FAILED":
      return "실패했어요";
    case "STOPPED":
      return "그만뒀어요";
  }
}

/** 다시 열었을 때 대화 위쪽에 보이는 안내다(spec REQ7) */
export function attentionNoticeText(count: number): string {
  return `확인할 일 ${count}건`;
}

/**
 * 「다시 맡기기」 가 입력창에 채울 원래 요청이다. 카드를 그린 답의 바로 앞 사람 메시지다. 찾지 못하면 null 이다.
 */
export function originalRequest(
  turns: readonly {
    role: string;
    content: string;
    executionId?: number | null;
  }[],
  answerExecutionId: number,
): string | null {
  const index = turns.findIndex(
    (turn) =>
      turn.role === "ASSISTANT" && turn.executionId === answerExecutionId,
  );
  for (let at = index - 1; at >= 0; at -= 1) {
    if (turns[at].role === "USER") return turns[at].content;
  }
  return null;
}

/** 응답을 계약대로 읽는다. 모양이 틀린 카드는 버린다 */
export function safeTaskCards(value: unknown): TaskCards {
  const row =
    value && typeof value === "object" && !Array.isArray(value)
      ? (value as Record<string, unknown>)
      : {};
  const cards = Array.isArray(row.cards) ? row.cards : [];
  return {
    cards: cards
      .map(safeTaskCard)
      .filter((card): card is TaskCard => card !== null),
    recheckAt: typeof row.recheckAt === "string" ? row.recheckAt : null,
  };
}

function safeTaskCard(value: unknown): TaskCard | null {
  if (!value || typeof value !== "object" || Array.isArray(value)) return null;
  const row = value as Record<string, unknown>;
  const number = (key: string) =>
    typeof row[key] === "number" ? (row[key] as number) : null;
  const ids = (key: string) =>
    Array.isArray(row[key])
      ? (row[key] as unknown[]).filter(
          (id): id is string => typeof id === "string",
        )
      : [];
  const taskId = number("taskId");
  const answerExecutionId = number("answerExecutionId");
  const state = row.state as TaskCardState;
  if (
    taskId === null ||
    answerExecutionId === null ||
    !STATES.includes(state) ||
    typeof row.startedAt !== "string"
  )
    return null;
  const agent =
    row.agent && typeof row.agent === "object"
      ? (row.agent as AgentLabel)
      : null;
  return {
    taskId,
    answerExecutionId,
    state,
    agent,
    startedAt: row.startedAt,
    handoffIds: ids("handoffIds"),
    approvalIds: ids("approvalIds"),
    resultMessageId: number("resultMessageId"),
    resultExecutionId: number("resultExecutionId"),
  };
}
