/**
 * 큰 작업 카드(하위 작업이 둘 이상인 일 카드)의 줄 값과 셈이다. 줄 상태와 문구는 `docs/features/agent/multi-task-card/spec.md` 의 「하위 작업
 * 줄의 상태」 표, 카드 응답의 모양은 같은 기능 design.md 의 「카드 응답」 이 갖는다.
 * Node 테스트가 읽는 런타임 모듈이라 상대 import 를 쓴다(rule-59).
 */
import type { components } from "@/lib/contracts/generated/control-plane";
import type { ContractFieldsCovered } from "@/lib/contract-fields";
import type { AgentLabel } from "./delegation.ts";
import { safeExpiredLogin, type ExpiredLogin } from "./closed-login.ts";
import { safeDelegatedAsks, type DelegatedAsk } from "./delegated-ask.ts";
import { keepValidRows } from "../../packages/shared/src/lib/control-plane-log.ts";
import { taskStateText, type TaskCard } from "./task-card.ts";
import {
  safeProgress,
  taskProgressLine,
  type TaskProgress,
} from "./task-progress.ts";
import { safeWorkReport, type WorkReport } from "./work-report.ts";

/** 하위 작업 줄의 상태다. 서버의 `SubtaskLineState` 와 같은 값이다 */
export type SubtaskLineState =
  | "RUNNING"
  | "QUEUED"
  | "WAITING_PREVIOUS"
  | "BROWSER_WAIT"
  | "NEEDS_ACTION"
  | "TIMED_OUT"
  | "SUCCEEDED"
  | "FAILED"
  | "SKIPPED"
  | "STOPPED";

const LINE_STATES: readonly SubtaskLineState[] = [
  "RUNNING",
  "QUEUED",
  "WAITING_PREVIOUS",
  "BROWSER_WAIT",
  "NEEDS_ACTION",
  "TIMED_OUT",
  "SUCCEEDED",
  "FAILED",
  "SKIPPED",
  "STOPPED",
];

/** 일 카드의 하위 작업 줄 하나다. 서버의 `SubtaskLineView` 가운데 큰 작업 카드 화면이 쓰는 칸이다 */
export type SubtaskLine = {
  subtaskId: number;
  /** 비서가 붙인 줄 이름이다. 모델이 쓴 글이라 평문으로만 그린다 */
  name: string;
  agent: AgentLabel | null;
  state: SubtaskLineState;
  /** 진행 중이거나 확인 필요, 브라우저 대기인 줄의 한 줄이다 */
  progress: TaskProgress | null;
  handoffIds: string[];
  approvalIds: string[];
  /**
   * 이 줄의 하위 작업 실행이 띄운 상품 고르기 카드 번호다. 만든 차례다. 화면은 이 카드를 답 아래가 아니라 줄 안에 그린다
   * (docs/features/connectors/purchase-flow/design.md 의 「PR7 카드 한 장(웹)」). 옛 서버 응답과 라우트를 거치지 않은 값에는 없을 수 있어
   * 화면은 `?? []` 로 꺼낸다
   */
  offerIds?: string[];
  /** 이 줄의 맡은 에이전트와 그 아래 맡긴 실행이 올린 질문 카드다(delegated-ask design 「카드 응답」). 없을 수 있다(`TaskCard.asks`) */
  asks?: DelegatedAsk[];
  /** 맡은 에이전트가 남긴 마지막 보고다. 없으면 null 이고 지금처럼 상태 문구와 결과 글만 보인다(spec DECISION45) */
  report: WorkReport | null;
  /** 이 하위 작업의 모든 실행이 마친 도구 호출 수다. 「작업 과정 보기(조작 N번)」 의 N 이다(spec DECISION58) */
  stepCount: number;
  /**
   * 이 하위 작업의 모든 실행이 마지막으로 도구 호출을 마친 시각이다. 진행 띠가 가장 최근에 움직인 일을 고른다(work-in-view spec REQ5). 마친 호출이
   * 없거나 옛 서버 응답이면 null 이다. 라우트를 거치지 않은 값에는 없을 수 있다
   */
  lastStepAt?: string | null;
  /** 시간 지남 줄의 까닭이다. `BROWSER` 는 브라우저 차례를 너무 오래 기다려 포기한 줄이다. LOGIN 은 로그인 카드가 만료된 줄이다 */
  timedOut?: "BROWSER" | "LOGIN" | null;
  loginExpiredSubtaskId?: number | null;
  /** 로그인 만료로 끝난 줄의 로그인 카드다. "다시 열기" 를 이 카드로 보낸다. 그 밖의 줄은 null 이거나 칸이 없다 */
  expiredLogin?: ExpiredLogin | null;
};

/** 줄 결과 읽기의 답이다. `text` 는 맡은 에이전트가 쓴 글이라 화면은 바깥 글로 그린다 */
export type SubtaskResult = {
  subtaskId: number;
  status: string;
  text: string | null;
};

/** 끝나지 않은 줄인가. 그만두기 단추는 이 줄에만 있다(spec REQ7) */
export function subtaskOpen({
  state,
  timedOut,
}: Pick<SubtaskLine, "state" | "timedOut">): boolean {
  return (
    timedOut !== "LOGIN" &&
    state !== "SUCCEEDED" &&
    state !== "FAILED" &&
    state !== "SKIPPED" &&
    state !== "STOPPED"
  );
}

/** 큰 작업 카드로 그릴 일 카드인가. 하위 작업이 하나인 일 카드는 지금 카드 모양이다(spec DECISION12) */
export function isMultiWork(card: TaskCard): boolean {
  return card.workId !== null && card.subtasks.length >= 2;
}

/** 큰 작업 카드 머리의 이름이다. 비서가 일 이름을 붙이지 않았으면 「맡긴 일」 이다(spec DECISION53) */
export function workCardName(card: Pick<TaskCard, "workTitle">): string {
  const title = card.workTitle?.trim();
  return title ? title : "맡긴 일";
}

/** 일 카드 머리의 상태 글이다. 끝난 카드에 반영하지 않은 칸이 남았으면 「일부 끝남」 이다(spec DECISION49) */
export function workStateText(card: Pick<TaskCard, "state" | "partial">) {
  if (card.state === "FAILED") return "실패";
  return card.state === "SUCCEEDED" && card.partial
    ? "일부 끝남"
    : taskStateText(card.state);
}

/**
 * 줄에 보일 상태 문구다(spec 「하위 작업 줄의 상태」 표). 진행 중은 마지막 안내나 도구 문구이고, 둘 다 없으면 「진행 중이에요」 다. 브라우저
 * 대기는 서버가 준 글(`다른 작업이 브라우저를 쓰는 중이에요 · 앞에 N건` 이나 `브라우저를 돌려주시면 이어 할게요`)이고, 없으면 앞에 선 수 없이 보인다.
 */
export function subtaskStateText(
  line: Pick<
    SubtaskLine,
    "state" | "progress" | "timedOut" | "loginExpiredSubtaskId"
  >,
): string {
  switch (line.state) {
    case "RUNNING":
      return taskProgressLine(line.progress)?.text ?? "진행 중이에요";
    case "QUEUED":
      return "차례를 기다려요";
    case "WAITING_PREVIOUS":
      return "앞 작업을 기다려요";
    case "BROWSER_WAIT":
      return (
        line.progress?.text?.trim() || "다른 작업이 브라우저를 쓰는 중이에요"
      );
    case "NEEDS_ACTION":
      return "확인이 필요해요";
    case "TIMED_OUT":
      return line.timedOut === "LOGIN" ? "시간 지남" : "시간이 지났어요";
    case "SUCCEEDED":
      return "끝났어요";
    case "FAILED":
      return "실패했어요";
    case "SKIPPED":
      return line.loginExpiredSubtaskId
        ? "못 함 · 앞 작업의 로그인 시간이 지났어요."
        : "앞 작업이 실패해 하지 않았어요";
    case "STOPPED":
      return "그만뒀어요";
  }
}

/** 사람이 브라우저를 쥐어 기다리는 줄인가. 줄에 「돌려주기」 를 붙인다(browser-lock 스펙 REQ8). */
export function waitsForGiveBack(
  line: Pick<SubtaskLine, "state" | "progress">,
): boolean {
  return (
    line.state === "BROWSER_WAIT" &&
    line.progress?.browserWait?.reason === "HUMAN"
  );
}

/**
 * 다른 작업이 확인을 기다리며 브라우저를 붙잡아 기다리는 줄이면 그 작업의 대화를 돌려준다. 그 줄이 아니면 `undefined`, 열 수 없는
 * 대화면 `null` 이다. 줄에 「돌려주기」 대신 그 대화로 가는 링크를 붙인다(browser-single-screen 스펙 REQ6).
 */
export function heldWait(
  line: Pick<SubtaskLine, "state" | "progress">,
): string | null | undefined {
  const wait = line.progress?.browserWait;
  return line.state === "BROWSER_WAIT" && wait?.reason === "HELD"
    ? wait.conversationId
    : undefined;
}

/**
 * 큰 작업 카드 머리의 셈이다. 끝난 카드에 실패, 못 함, 그만둠인 줄이 섞였으면 「4건 중 1건 실패, 1건 못 함」 이다(spec REQ5). 그 밖은
 * 「3건 가운데 1건 끝남」 이고(spec REQ13), 진행 중에 실패한 줄이 있으면 뒤에 붙인다.
 */
export function workCountText(
  card: Pick<TaskCard, "state" | "subtasks">,
): string {
  const lines = card.subtasks;
  const count = (state: SubtaskLineState) =>
    lines.filter((line) => line.state === state).length;
  const expired = lines.filter((line) => line.timedOut === "LOGIN").length;
  const parts = (
    [
      ["FAILED", "실패"],
      ["TIMED_OUT", "시간 지남"],
      ["SKIPPED", "못 함"],
      ["STOPPED", "그만둠"],
    ] as const
  )
    .map(
      ([state, word]) =>
        [state === "TIMED_OUT" ? expired : count(state), word] as const,
    )
    .filter(([n]) => n > 0)
    .map(([n, word]) => `${n}건 ${word}`);
  const ended =
    (card.state === "SUCCEEDED" && !expired) ||
    (card.state === "TIMED_OUT" && expired && !lines.some(subtaskOpen)) ||
    card.state === "FAILED" ||
    card.state === "STOPPED";
  if (ended && parts.length > 0)
    return `${lines.length}건 중 ${parts.join(", ")}`;
  return [
    `${lines.length}건 가운데 ${count("SUCCEEDED")}건 끝남`,
    ...parts,
  ].join(", ");
}

/**
 * 위 막대 「확인할 일 N건」 에 이 카드가 더하는 수다. 사람 손을 기다리는 하위 작업마다 센다(spec REQ9, DECISION16). 확인 필요가 아닌 카드는
 * 0, 확인 필요인데 줄이 없거나(맡긴 일 카드와 하나인 일) 확인 필요 줄을 아직 못 읽었으면 1이다.
 */
export function cardNeedsCount(
  card: Pick<TaskCard, "state" | "subtasks">,
): number {
  if (card.state !== "NEEDS_ACTION") return 0;
  const lines = card.subtasks.filter(
    (line) => line.state === "NEEDS_ACTION",
  ).length;
  return Math.max(1, lines);
}

/** 카드 응답의 `subtasks` 를 계약대로 읽는다. 모양이 틀린 줄은 버린다 */
export function safeSubtaskLines(value: unknown): SubtaskLine[] {
  return keepValidRows(
    Array.isArray(value) ? value : [],
    safeSubtaskLine,
    "/api/v1/chat/conversations/:id/tasks",
  );
}

/** 줄 결과 읽기의 답을 계약대로 읽는다. 모양이 틀리면 null 이다 */
export function safeSubtaskResult(value: unknown): SubtaskResult | null {
  if (!value || typeof value !== "object" || Array.isArray(value)) return null;
  const { subtaskId, status, text } = value as Record<string, unknown>;
  if (typeof subtaskId !== "number" || typeof status !== "string") return null;
  if (text !== null && text !== undefined && typeof text !== "string")
    return null;
  return { subtaskId, status, text: typeof text === "string" ? text : null };
}

function safeSubtaskLine(value: unknown): SubtaskLine | null {
  if (!value || typeof value !== "object" || Array.isArray(value)) return null;
  const row = value as Record<string, unknown>;
  const state = row.state as SubtaskLineState;
  if (
    typeof row.subtaskId !== "number" ||
    typeof row.name !== "string" ||
    !LINE_STATES.includes(state)
  )
    return null;
  const ids = (key: string) =>
    Array.isArray(row[key])
      ? (row[key] as unknown[]).filter(
          (id): id is string => typeof id === "string",
        )
      : [];
  return {
    subtaskId: row.subtaskId,
    name: row.name,
    agent:
      row.agent && typeof row.agent === "object"
        ? (row.agent as AgentLabel)
        : null,
    state,
    progress: safeProgress(row.progress),
    handoffIds: ids("handoffIds"),
    approvalIds: ids("approvalIds"),
    offerIds: ids("offerIds"),
    asks: safeDelegatedAsks(row.asks),
    report: safeWorkReport(row.report),
    stepCount:
      Number.isInteger(row.stepCount) && (row.stepCount as number) > 0
        ? (row.stepCount as number)
        : 0,
    lastStepAt:
      typeof row.lastStepAt === "string" &&
      !Number.isNaN(Date.parse(row.lastStepAt))
        ? row.lastStepAt
        : null,
    timedOut:
      row.timedOut === "BROWSER" || row.timedOut === "LOGIN"
        ? row.timedOut
        : null,
    ...("expiredLogin" in row
      ? { expiredLogin: safeExpiredLogin(row.expiredLogin) }
      : {}),
    ...("loginExpiredSubtaskId" in row
      ? {
          loginExpiredSubtaskId:
            typeof row.loginExpiredSubtaskId === "number" &&
            Number.isSafeInteger(row.loginExpiredSubtaskId) &&
            row.loginExpiredSubtaskId > 0
              ? row.loginExpiredSubtaskId
              : null,
        }
      : {}),
  };
}

type S = components["schemas"];

/** 위 화면 타입이 계약의 하위 작업 줄과 결과 글 칸을 모두 받는지 타입 검사가 본다 */
export const SUBTASK_LINE_CONTRACT_FIELDS: [
  ContractFieldsCovered<S["SubtaskLineView"], SubtaskLine>,
  ContractFieldsCovered<S["SubtaskResultView"], SubtaskResult>,
] = [{}, {}];
