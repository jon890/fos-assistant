/**
 * 대화의 맡긴 일 카드 값이다. 상태 모델은 `docs/features/chat/mobile-default-chat/design.md` 의 「맡긴 일 카드의 상태 모델」 이 갖는다.
 * Node 테스트가 읽는 런타임 모듈이라 상대 import 를 쓴다(rule-59).
 */
import type { components } from "@/lib/contracts/generated/control-plane";
import type { ContractFieldsCovered } from "@/lib/contract-fields";
import type { AgentLabel } from "./delegation.ts";
import { keepValidRows } from "../../packages/shared/src/lib/control-plane-log.ts";
import { safeElsewhere, type ElsewhereWaiting } from "./elsewhere-waiting.ts";
import {
  closeOpenAsks,
  safeDelegatedAsks,
  type DelegatedAsk,
} from "./delegated-ask.ts";
import { safeProgress, type TaskProgress } from "./task-progress.ts";
import {
  safeSubtaskLines,
  subtaskOpen,
  type SubtaskLine,
} from "./work-card.ts";
import { safeWorkPlan, type WorkPlan } from "./work-plan.ts";

export type { ElsewhereWaiting } from "./elsewhere-waiting.ts";
export { originalRequest } from "./task-request.ts";
export {
  taskProgressLine,
  type TaskProgress,
  type TaskProgressLine,
} from "./task-progress.ts";

/**
 * 카드 상태다. `TIMED_OUT` 은 확인 필요와 진행 중인 줄이 없고 고르기 카드나 구매 승인 카드의 수명이 지난 줄이 있는 일 카드다
 * (docs/features/agent/multi-task-card/design.md 의 「플러그인 카드 기다림과 단계 보기(2026-12-07)」). `PLAN` 은 시작하지
 * 않은 계획 카드다. 진행 중으로도 끝남으로도 세지 않는다(plan-preview design 「카드 응답」). `DEFERRED` 는 카드의 결제를 나중에 하기로
 * 내려 결제 할 일로 옮긴 카드다. 끝나지 않고 멈춘 채 남고, 이어 가기는 할 일의 「지금 하기」 가 맡는다(payment-handoff 스펙 DECISION18)
 */
export type TaskCardState =
  | "NEEDS_ACTION"
  | "RUNNING"
  | "TIMED_OUT"
  | "SUCCEEDED"
  | "FAILED"
  | "STOPPED"
  | "PLAN"
  | "DEFERRED";

const STATES: readonly TaskCardState[] = [
  "NEEDS_ACTION",
  "RUNNING",
  "TIMED_OUT",
  "SUCCEEDED",
  "FAILED",
  "STOPPED",
  "PLAN",
  "DEFERRED",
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
  /** 카드를 붙일 비서 답의 실행 번호다 */
  answerExecutionId: number | null;
  /** `/` 스킬을 맡긴 질문 메시지다. 예약 작업과 브리핑에서 생긴 일 카드는 두 자리 값이 모두 비어 있어 끝나면 결과 답 아래로 간다 */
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
   * (docs/features/chat/agent-avatar/design.md 의 DECISION11). 일 카드는 기준 실행이 없어 비어 있을 수 있다
   */
  delegationIds: number[];
  /**
   * 맡길 때 모델이 준 작업 이름(예: 「두유 주문」)이다. 있으면 카드 머리에 맡은 에이전트 이름 대신 보인다. 이름 없이
   * 맡긴 카드는 null 이다(docs/features/connectors/purchase-flow/design.md 의 「PR5 진행 표시」)
   */
  title: string | null;
  /**
   * 일 카드의 하위 작업 줄이다. 맡긴 일 카드는 비어 있다. 둘 이상이면 큰 작업 카드로 그린다
   * (docs/features/agent/multi-task-card/design.md 의 「카드 응답」)
   */
  subtasks: SubtaskLine[];
  /** 큰 작업 카드의 일 이름이다. 비서가 붙인 이름이라 평문으로만 그린다. 없으면 null 이다 */
  workTitle: string | null;
  /** 일 카드의 질문 카드다(delegated-ask design 「카드 응답」) */
  asks: DelegatedAsk[];
  /** 끝난 일 카드의 끝남인 줄 보고에 반영하지 않은 칸이 남았다. 머리가 「일부 끝남」 이다 */
  partial: boolean;
  /** 계획으로 만든 일의 단계와 조건이다(plan-preview design 「카드 응답」) */
  plan: WorkPlan | null;
  /** 계획으로 시작한 일의 「조건:」 줄 글이다. 비서가 쓴 글과 사용자가 고른 값이라 평문으로만 그린다. 없으면 null 이다 */
  conditions: string | null;
  /**
   * 카드가 마지막으로 사람 차례가 된 시각이다. 사람 차례가 끝나도 남는다. 없으면 옮기지 않는다
   * (docs/features/agent/work-in-view/design.md 의 "옮길 자리 계산")
   */
  movedAt: string | null;
  /** `movedAt` 에 대화의 마지막이던 메시지 번호다. 이 메시지가 원래 자리보다 뒤면 카드를 이 메시지 아래에 그린다. 없으면 null 이다 */
  movedAfterMessageId: number | null;
  /** `/` 스킬로 맡긴 일 카드를 다른 답의 카드와 견줄 실행 번호다. 맡긴 시각까지 시작한 마지막 실행이다. 다른 카드는 null 이다 */
  orderExecutionId: number | null;
};

/** 결과 전달 묶음의 번호와 상태다. 서버의 `DeliveryRef` 와 같은 모양이다. 다시 전달 단추가 쓴다 */
export type DeliveryRef = {
  deliveryId: number;
  status: string;
  /** `failedDeliveries` 에서 단추를 그릴 메시지 번호다. 없으면 대화 끝이다 */
  afterMessageId?: number | null;
};

export type TaskCards = {
  cards: TaskCard[];
  /** 알림 줄도 결과 답도 없어 대화 끝에 다시 전달 단추를 그릴 묶음이다 */
  failedDeliveries: DeliveryRef[];
  /** 아직 카드가 아닌 맡김이 카드가 될 가장 이른 시각이다. 화면이 이때 다시 읽는다 */
  recheckAt: string | null;
  /** 기본 대화를 물었을 때만 차는 다른 대화의 기다리는 것이다(single-chat-ui design 「위 막대 한 줄(PR1)」) */
  elsewhere: ElsewhereWaiting[];
};

/**
 * 맡긴 일 응답에 함께 오는 확인할 것의 열쇠다. 다른 대화에서 기다리는 승인과 넘기기, 다시 전달할 결과다. 입력창 위 진행 띠가 알리지 않아
 * 앞에 없던 열쇠가 생기면 「새 메시지」 를 켠다. 수가 줄면 열쇠가 빠지기만 한다.
 */
export function waitingKeys({
  elsewhere,
  failedDeliveries,
}: Pick<TaskCards, "elsewhere" | "failedDeliveries">): string[] {
  const each = (count: number, key: string) =>
    Array.from({ length: count }, (_, index) => `${key}:${index}`);
  return [
    ...elsewhere.flatMap(({ conversationId, approvals, handoffs }) => [
      ...each(approvals, `approval:${conversationId}`),
      ...each(handoffs, `handoff:${conversationId}`),
    ]),
    ...failedDeliveries.map(
      ({ deliveryId, status }) => `delivery:${deliveryId}:${status}`,
    ),
  ];
}

/**
 * 「맡긴 일 N건」 에 세는 카드인가. 끝난 카드는 한 줄로 접혀 수에서 빠진다(spec DECISION5). 시간이 지난 카드도 세지 않는다
 * (multi-task-card design 「플러그인 카드 기다림과 단계 보기」 의 위 막대 셈)
 */
export function taskActive(card: Pick<TaskCard, "state">): boolean {
  return card.state === "NEEDS_ACTION" || card.state === "RUNNING";
}

/** 로그인 만료로 끝난 카드와 달리 상품 선택 등에서 멈춘 카드는 그만둘 수 있다. */
export function taskStoppable(
  card: Pick<TaskCard, "state"> & Partial<Pick<TaskCard, "subtasks">>,
): boolean {
  return (
    taskActive(card) ||
    (card.state === "TIMED_OUT" &&
      (!card.subtasks?.length || card.subtasks.some(subtaskOpen)))
  );
}

/**
 * 끝난 카드인가. 로그인 만료로 끝난 카드도 든다. 시작하지 않은 계획과 나중에 하기로 멈춘 카드는 끝나지 않았다.
 */
export function taskEnded(
  card: Pick<TaskCard, "state"> & Partial<Pick<TaskCard, "subtasks">>,
): boolean {
  return (
    card.state !== "PLAN" && card.state !== "DEFERRED" && !taskStoppable(card)
  );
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
  card: Pick<TaskCard, "state"> & Partial<Pick<TaskCard, "subtasks">>,
  work = false,
): ("history" | "stop")[] {
  const active = taskStoppable(card);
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
 * 그만둔 번호의 카드를 화면에 그릴 모양으로 바꾼다. 서버가 아직 진행 중이나 확인 필요로 읽어도 그만둔 카드로 접고, 큰 작업 카드의 끝나지 않은 줄도
 * 그만둠으로 둔다. 서버가 끝남이나 실패로 읽으면 그 값을 따른다
 */
export function withStopped(
  cards: readonly TaskCard[],
  stopped: ReadonlySet<string>,
): TaskCard[] {
  return cards.map((card) =>
    stopped.has(taskCardKey(card)) && taskStoppable(card)
      ? {
          ...card,
          state: "STOPPED",
          progress: null,
          handoffIds: [],
          summarizing: false,
          asks: closeOpenAsks(card.asks),
          // 큰 작업 카드의 끝나지 않은 줄도 그만둠이다. 접힌 카드를 펼쳐도 옛 넘기기 카드가 보이지 않는다.
          subtasks: card.subtasks.map((line) =>
            subtaskOpen(line)
              ? {
                  ...line,
                  state: "STOPPED",
                  progress: null,
                  handoffIds: [],
                  asks: closeOpenAsks(line.asks),
                }
              : line,
          ),
        }
      : card,
  );
}

/**
 * 줄 그만두기 답의 카드로 화면의 카드를 바꿀 때 쓴다. 화면에서 이미 끝난 줄이 답에서 끝나지 않은 줄이면 화면의 줄을 둔다.
 * 두 줄을 연달아 그만두면 먼저 보낸 답이 늦게 와도 뒤에 그만둔 줄이 진행 중으로 돌아가지 않는다. 다음 다시 읽기가 서버 값으로 맞춘다
 */
export function keepEndedLines(shown: TaskCard, answer: TaskCard): TaskCard {
  return {
    ...answer,
    subtasks: answer.subtasks.map((line) => {
      const before = shown.subtasks.find(
        (row) => row.subtaskId === line.subtaskId,
      );
      return before && !subtaskOpen(before) && subtaskOpen(line)
        ? before
        : line;
    }),
  };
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
    case "TIMED_OUT":
      return "시간이 지났어요";
    case "SUCCEEDED":
      return "끝났어요";
    case "FAILED":
      return "실패했어요";
    case "STOPPED":
      return "그만뒀어요";
    case "PLAN":
      return "시작 전";
    case "DEFERRED":
      return "나중에 하기로 했어요";
  }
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

/** 답 없이 실패한 다시 전달 묶음을 읽는다. 서버는 `DeliveryRef(deliveryId, status, afterMessageId)` 로 준다 */
export function safeFailedDeliveries(value: unknown): DeliveryRef[] {
  return keepValidRows(
    Array.isArray(value) ? value : [],
    safeDeliveryRef,
    "/api/v1/chat/conversations/:id/tasks",
  );
}

function safeDeliveryRef(value: unknown): DeliveryRef | null {
  if (!value || typeof value !== "object" || Array.isArray(value)) return null;
  const { deliveryId, status, afterMessageId } = value as Record<
    string,
    unknown
  >;
  if (typeof deliveryId !== "number" || typeof status !== "string") return null;
  return typeof afterMessageId === "number"
    ? { deliveryId, status, afterMessageId }
    : { deliveryId, status };
}

/** 카드 하나를 계약대로 읽는다. 모양이 틀리면 null 이다. 계획 시작 라우트가 답의 카드를 읽을 때도 쓴다 */
export function safeTaskCard(value: unknown): TaskCard | null {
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
  const anchored = answerExecutionId !== null || anchorMessageId !== null;
  const state = row.state as TaskCardState;
  if (
    (taskId === null ? workId === null : !anchored) ||
    !STATES.includes(state) ||
    typeof row.startedAt !== "string"
  )
    return null;
  // 계획 카드는 계획이 있어야 그린다. 계획을 읽지 못한 카드는 단추 없는 빈 카드가 되지 않게 버린다.
  const plan = safeWorkPlan(row.plan);
  if (state === "PLAN" && plan === null) return null;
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
    subtasks: safeSubtaskLines(row.subtasks),
    workTitle:
      typeof row.workTitle === "string" && row.workTitle.trim() !== ""
        ? row.workTitle.trim()
        : null,
    asks: safeDelegatedAsks(row.asks),
    partial: row.partial === true,
    plan,
    conditions:
      typeof row.conditions === "string" && row.conditions.trim() !== ""
        ? row.conditions.trim()
        : null,
    movedAt: typeof row.movedAt === "string" ? row.movedAt : null,
    movedAfterMessageId:
      typeof row.movedAfterMessageId === "number"
        ? row.movedAfterMessageId
        : null,
    orderExecutionId:
      typeof row.orderExecutionId === "number" ? row.orderExecutionId : null,
    delegationIds: Array.isArray(row.delegationIds)
      ? (row.delegationIds as unknown[]).filter(
          (id): id is number => typeof id === "number",
        )
      : [],
  };
}

type S = components["schemas"];

/** 위 화면 타입이 계약의 맡긴 일 카드 칸을 모두 받는지 타입 검사가 본다 */
export const TASK_CARD_CONTRACT_FIELDS: [
  ContractFieldsCovered<S["TaskCardView"], TaskCard>,
  ContractFieldsCovered<S["TaskCardsView"], TaskCards>,
  ContractFieldsCovered<S["TaskStopView"], TaskStop>,
  ContractFieldsCovered<NonNullable<S["DeliveryRef"]>, DeliveryRef>,
] = [{}, {}, {}, {}];
