/**
 * 대화의 맡긴 일 카드 값이다. 상태 모델은 `docs/features/chat/mobile-default-chat/design.md` 의 「맡긴 일 카드의 상태 모델」 이 갖는다.
 * Node 테스트가 읽는 런타임 모듈이라 상대 import 를 쓴다(rule-59).
 */
import type { AgentLabel } from "./delegation.ts";
import { keepValidRows } from "../../packages/shared/src/lib/control-plane-log.ts";
import { isConversationId } from "./conversation-id.ts";
import {
  toolLabel,
  type ConnectorToolName,
} from "../../packages/shared/src/lib/tool-label.ts";

export type TaskCardState =
  "NEEDS_ACTION" | "RUNNING" | "SUCCEEDED" | "FAILED" | "STOPPED";

const STATES: readonly TaskCardState[] = [
  "NEEDS_ACTION",
  "RUNNING",
  "SUCCEEDED",
  "FAILED",
  "STOPPED",
];

/**
 * 맡긴 일 카드 하나다. `TaskCardView` 를 그대로 받는다. 맡긴 일 카드는 `taskId`, 일 카드는 `workId` 가 찬다. 둘은 다른 표의 번호라
 * 화면은 `taskCardKey` 로 가른다(multi-task-card design DECISION9)
 */
export type TaskCard = {
  /** 맡긴 일 카드의 기준 실행 번호다. 일 카드는 null 이다 */
  taskId: number | null;
  /** 일 카드의 일 번호다. 맡긴 일 카드는 null 이다 */
  workId: number | null;
  /** 이 번호의 답 아래에 카드를 그린다. 없으면(사람이 `/` 스킬로 맡긴 일) 대화 끝에 그린다 */
  answerExecutionId: number | null;
  /** `answerExecutionId` 가 없는 일 카드를 낸 질문 메시지다 */
  anchorMessageId: number | null;
  /** 일의 하위 작업이 모두 끝나 결과 답을 기다리거나 쓰는 중이다 */
  summarizing: boolean;
  /** 일 카드의 결과 답 묶음이다. 다시 전달 단추가 쓴다 */
  resultDelivery: DeliveryRef | null;
  state: TaskCardState;
  agent: AgentLabel | null;
  startedAt: string;
  handoffIds: string[];
  approvalIds: string[];
  resultMessageId: number | null;
  resultExecutionId: number | null;
  /** 진행 중이거나 확인 필요인 카드의 한 줄이다. 끝난 카드이거나 안내도 도구도 없으면 null 이다 */
  progress: TaskProgress | null;
  /**
   * 이 카드가 보는 맡긴 실행 번호다. 그 실행들의 도구 사건으로 맡은 에이전트 캐릭터의 모습을 고른다
   * (docs/features/chat/agent-avatar/design.md 의 DECISION11). 옛 서버 응답에는 없어 카드 번호 하나로 본다.
   * 화면은 라우트가 읽은 값을 그대로 받으므로 없을 수 있다고 보고 `taskDelegationIds` 로 꺼낸다.
   */
  delegationIds?: number[];
  /**
   * 맡길 때 모델이 준 작업 이름(예: 「두유 주문」)이다. 있으면 카드 머리에 맡은 에이전트 이름 대신 보인다. 옛 서버 응답과 이름 없이
   * 맡긴 카드에는 없다(docs/features/connectors/purchase-flow/design.md 의 「PR5 진행 표시」)
   */
  title?: string | null;
};

/**
 * 카드 한 줄의 원본이다. 맡은 에이전트의 마지막 중간 안내(`text`)가 있으면 그것이고, 없으면 마지막으로 시작한 도구다(spec
 * mobile-default-chat DECISION4).
 */
export type TaskProgress = {
  text: string | null;
  toolName: string | null;
  connector: ConnectorToolName | null;
};

/** 카드에 보일 한 줄이다. 중간 안내면 화면이 「비서 안내」 라벨을 붙인다 */
export type TaskProgressLine = { interim: boolean; text: string };

/** 결과 전달 묶음의 번호와 상태다. 서버의 `DeliveryRef` 와 같은 모양이다. 다시 전달 단추가 쓴다 */
export type DeliveryRef = { deliveryId: number; status: string };

export type TaskCards = {
  cards: TaskCard[];
  /** 알림 줄도 결과 답도 없어 대화 끝에 다시 전달 단추를 그릴 묶음이다 */
  failedDeliveries: DeliveryRef[];
  /** 아직 카드가 아닌 맡김이 카드가 될 가장 이른 시각이다. 화면이 이때 다시 읽는다 */
  recheckAt: string | null;
  /** 기본 대화를 물었을 때만 차는 다른 대화의 기다리는 것이다(single-chat-ui design 「위 막대 한 줄(PR1)」) */
  elsewhere: ElsewhereWaiting[];
};

/** 다른 대화 하나에서 사람을 기다리는 승인과 넘기기의 수다. 제목은 모델이 지은 글일 수 있어 평문으로만 그린다 */
export type ElsewhereWaiting = {
  conversationId: string;
  title: string;
  approvals: number;
  handoffs: number;
};

/** 카드가 보는 맡긴 실행 번호다. 칸이 없으면 카드 번호 하나다 */
export function taskDelegationIds(card: TaskCard): number[] {
  // 일 카드는 기준 실행이 없다. 서버가 `delegationIds` 를 주지 않으면 맡긴 실행이 없는 것으로 본다.
  return card.delegationIds ?? (card.taskId === null ? [] : [card.taskId]);
}

/** 「맡긴 일 N건」 에 세는 카드인가. 끝난 카드는 한 줄로 접혀 수에서 빠진다(spec DECISION5) */
export function taskActive(card: TaskCard): boolean {
  return card.state === "NEEDS_ACTION" || card.state === "RUNNING";
}

/** 화면 안에서 카드를 가리키는 열쇠다. 맡긴 일 카드는 `task:<번호>`, 일 카드는 `work:<번호>` 다 */
export function taskCardKey(card: Pick<TaskCard, "taskId" | "workId">): string {
  return card.taskId !== null ? `task:${card.taskId}` : `work:${card.workId}`;
}

/**
 * 카드의 「⋯」 메뉴 항목이다. 그만두기는 진행 중과 확인 필요 카드에만 있다(single-chat-ui spec REQ9). 일 카드에는 진행 내역이 없다.
 * 진행 내역은 기준 실행의 실행 패널을 여는데 일 카드에는 기준 실행이 없다
 */
export function taskMenu(
  state: TaskCardState,
  work = false,
): ("history" | "stop")[] {
  const active = state === "NEEDS_ACTION" || state === "RUNNING";
  if (work) return active ? ["stop"] : [];
  return active ? ["history", "stop"] : ["history"];
}

/** 그만두기의 답이다. 뜻은 `docs/features/chat/single-chat-ui/design.md` 의 「그만두기(PR4)」 가 갖는다 */
export type TaskStopResult = "STOPPED" | "ALREADY_ENDED" | "APPROVED_RUNNING";

const STOP_RESULTS: readonly TaskStopResult[] = [
  "STOPPED",
  "ALREADY_ENDED",
  "APPROVED_RUNNING",
];

export type TaskStop = { result: TaskStopResult; card: TaskCard | null };

/** 그만두기 답을 계약대로 읽는다. 모양이 틀리면 null 이다. 카드가 틀리면 카드만 비운다 */
export function safeTaskStop(value: unknown): TaskStop | null {
  if (!value || typeof value !== "object" || Array.isArray(value)) return null;
  const row = value as Record<string, unknown>;
  const result = row.result as TaskStopResult;
  if (!STOP_RESULTS.includes(result)) return null;
  return { result, card: safeTaskCard(row.card) };
}

/** 그만두기 답 뒤에 그 카드 안에 보일 한 줄이다. 멈췄으면 카드가 접히므로 글이 없다 */
export function taskStopNotice(result: TaskStopResult): string | null {
  switch (result) {
    case "ALREADY_ENDED":
      return "이미 끝났어요";
    case "APPROVED_RUNNING":
      return "승인한 작업을 마무리하는 중이에요";
    case "STOPPED":
      return null;
  }
}

/**
 * 그만둔 번호의 카드를 화면에 그릴 모양으로 바꾼다. 서버가 아직 진행 중이나 확인 필요로 읽어도 그만둔 카드로 접는다. 서버가 끝남이나 실패로 읽으면 그 값을 따른다
 */
export function withStopped(
  cards: readonly TaskCard[],
  stopped: ReadonlySet<string>,
): TaskCard[] {
  return cards.map((card) =>
    stopped.has(taskCardKey(card)) && taskActive(card)
      ? {
          ...card,
          state: "STOPPED",
          progress: null,
          handoffIds: [],
          summarizing: false,
        }
      : card,
  );
}

/**
 * 진행 중이거나 확인 필요인 카드의 「N분째」 다. 시작 뒤 1분이 안 지났으면 null 이다. 한 시간부터는 「N시간째」 다.
 * 시계는 화면이 1분마다 다시 읽어 넘기고 서버는 부르지 않는다.
 */
export function taskElapsedText(startedAt: string, now: number): string | null {
  const started = Date.parse(startedAt);
  if (Number.isNaN(started)) return null;
  const minutes = Math.floor((now - started) / 60_000);
  if (minutes < 1) return null;
  return minutes < 60 ? `${minutes}분째` : `${Math.floor(minutes / 60)}시간째`;
}

/** 카드 머리의 이름이다. 작업 이름이 있으면 그것이고, 없으면 맡은 에이전트 이름으로 「○○에게 맡긴 일」 이다 */
export function taskCardName(card: TaskCard, agentName: string): string {
  const title = card.title?.trim();
  return title ? title : `${agentName}에게 맡긴 일`;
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

/**
 * 카드의 한 줄이다. 중간 안내가 있으면 그 글이고, 없으면 작업 과정 블록과 같은 도구의 문구다. 진행 중이면 도는 꼴(「검색하고 있어요」), 확인
 * 필요처럼 멈춰 기다리면 끝난 꼴(「검색했어요」)이다. 둘 다 없으면 null 이다.
 */
export function taskProgressLine(
  progress: TaskProgress | null,
  running = true,
  summarizing = false,
): TaskProgressLine | null {
  if (summarizing) return { interim: false, text: "결과를 정리하고 있어요" };
  const text = progress?.text?.trim();
  if (text) return { interim: true, text };
  if (progress?.toolName)
    return {
      interim: false,
      text: toolLabel(progress.toolName, running, progress.connector),
    };
  return null;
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
  answerExecutionId: number | null,
): string | null {
  if (answerExecutionId === null) return null;
  const index = turns.findIndex(
    (turn) =>
      turn.role === "ASSISTANT" && turn.executionId === answerExecutionId,
  );
  for (let at = index - 1; at >= 0; at -= 1) {
    if (turns[at].role === "USER") return turns[at].content;
  }
  return null;
}

/** 응답을 계약대로 읽는다. 모양이 틀린 카드는 버리고 버린 수를 로그에 남긴다 */
export function safeTaskCards(value: unknown): TaskCards {
  const row =
    value && typeof value === "object" && !Array.isArray(value)
      ? (value as Record<string, unknown>)
      : {};
  const cards = Array.isArray(row.cards) ? row.cards : [];
  return {
    cards: keepValidRows(
      cards,
      safeTaskCard,
      "/api/v1/chat/conversations/:id/tasks",
    ),
    failedDeliveries: safeFailedDeliveries(row.failedDeliveries),
    recheckAt: typeof row.recheckAt === "string" ? row.recheckAt : null,
    elsewhere: keepValidRows(
      Array.isArray(row.elsewhere) ? row.elsewhere : [],
      safeElsewhere,
      "/api/v1/chat/conversations/:id/tasks",
    ),
  };
}

/** 대화 끝의 다시 전달 묶음을 읽는다. 서버는 `DeliveryRef(deliveryId, status)` 로 준다 */
export function safeFailedDeliveries(value: unknown): DeliveryRef[] {
  return keepValidRows(
    Array.isArray(value) ? value : [],
    safeDeliveryRef,
    "/api/v1/chat/conversations/:id/tasks",
  );
}

function safeDeliveryRef(value: unknown): DeliveryRef | null {
  if (!value || typeof value !== "object" || Array.isArray(value)) return null;
  const { deliveryId, status } = value as Record<string, unknown>;
  if (typeof deliveryId !== "number" || typeof status !== "string") return null;
  return { deliveryId, status };
}

function safeElsewhere(value: unknown): ElsewhereWaiting | null {
  if (!value || typeof value !== "object" || Array.isArray(value)) return null;
  const { conversationId, title, approvals, handoffs } = value as Record<
    string,
    unknown
  >;
  const count = (n: unknown) => Number.isInteger(n) && (n as number) >= 0;
  if (
    typeof conversationId !== "string" ||
    !isConversationId(conversationId) ||
    typeof title !== "string" ||
    !count(approvals) ||
    !count(handoffs)
  )
    return null;
  return {
    conversationId,
    title,
    approvals: approvals as number,
    handoffs: handoffs as number,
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
  const workId = number("workId");
  const answerExecutionId = number("answerExecutionId");
  const anchorMessageId = number("anchorMessageId");
  const state = row.state as TaskCardState;
  if (
    (taskId === null && workId === null) ||
    (answerExecutionId === null && anchorMessageId === null) ||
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
    workId: taskId === null ? workId : null,
    answerExecutionId,
    anchorMessageId,
    summarizing: row.summarizing === true,
    resultDelivery: safeDeliveryRef(row.resultDelivery),
    state,
    agent,
    startedAt: row.startedAt,
    handoffIds: ids("handoffIds"),
    approvalIds: ids("approvalIds"),
    resultMessageId: number("resultMessageId"),
    resultExecutionId: number("resultExecutionId"),
    progress: safeProgress(row.progress),
    title:
      typeof row.title === "string" && row.title.trim() !== ""
        ? row.title.trim()
        : null,
    delegationIds: Array.isArray(row.delegationIds)
      ? (row.delegationIds as unknown[]).filter(
          (id): id is number => typeof id === "number",
        )
      : taskId === null
        ? []
        : [taskId],
  };
}

function safeProgress(value: unknown): TaskProgress | null {
  if (!value || typeof value !== "object" || Array.isArray(value)) return null;
  const row = value as Record<string, unknown>;
  const text = typeof row.text === "string" ? row.text : null;
  const toolName = typeof row.toolName === "string" ? row.toolName : null;
  const connector =
    row.connector &&
    typeof row.connector === "object" &&
    typeof (row.connector as Record<string, unknown>).service === "string"
      ? {
          service: (row.connector as Record<string, unknown>).service as string,
          title:
            typeof (row.connector as Record<string, unknown>).title === "string"
              ? ((row.connector as Record<string, unknown>).title as string)
              : null,
        }
      : null;
  if (text === null && toolName === null) return null;
  return { text, toolName, connector };
}
