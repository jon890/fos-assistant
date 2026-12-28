/**
 * 맡기기 전 계획 카드의 값과 판정이다. 요구와 문구는 `docs/features/agent/plan-preview/spec.md`, 카드 응답의 모양과 기한은 같은 기능
 * design.md 의 「카드 응답」 과 「기한」 이 갖는다.
 * Node 테스트가 읽는 런타임 모듈이라 상대 import 를 쓴다(rule-59).
 */
import {
  serviceLocalDateTime,
  serviceWallTimeToIso,
} from "../../packages/shared/src/lib/service-time.ts";
import type { components } from "@/lib/contracts/generated/control-plane";
import type { ContractFieldsCovered } from "@/lib/contract-fields";

/** 계획의 상태다. 서버의 `WorkPlanState` 와 같은 값이다 */
export type WorkPlanState = "PLANNED" | "STARTED" | "EXPIRED" | "UNSTARTED";

const PLAN_STATES: readonly WorkPlanState[] = [
  "PLANNED",
  "STARTED",
  "EXPIRED",
  "UNSTARTED",
];

/** 시작 전에 고를 조건 질문이다. 비서가 쓴 글이라 평문으로만 그린다 */
export type WorkPlanQuestion = { key: string; label: string; chips: string[] };

/** 계획의 단계 한 줄이다. 시작하면 같은 이름과 순서의 하위 작업 줄이 된다 */
export type WorkPlanStep = {
  subtaskId: number;
  name: string;
  summary: string | null;
};

/** 일 카드의 `plan` 칸이다. 계획으로 시작한 일에는 진행 중에도 남는다 */
export type WorkPlan = {
  state: WorkPlanState;
  plannedAt: string;
  expiresAt: string;
  questions: WorkPlanQuestion[];
  known: string[];
  steps: WorkPlanStep[];
};

/** 「고칠게요」 로 보내는 고르던 조건 하나다. 서버의 `PlanChoice` 와 같은 모양이다 */
export type PlanChoice = { label: string; value: string };

/** 「고칠게요」 로 보낸 글에 딸린 요청 칸이다. 누른 계획의 일 번호와 보낼 때 고르던 조건이다 */
export type PlanEdit = { planWorkId: number; planChoices: PlanChoice[] };

/** 질문 `key` 마다 화면에서 고르던 값이다. 저장하지 않는다(spec REQ15) */
export type PlanChoices = Readonly<Record<string, string>>;

/** 직접 입력의 길이 상한이다. 서버의 `choices` 값 상한과 같다 */
export const PLAN_CHOICE_MAX = 100;

/** 「고칠게요」 가 입력창에 채우는 글이다(spec REQ8) */
export const PLAN_EDIT_PREFIX = "계획을 이렇게 고쳐 줘: ";

/**
 * 카드를 그릴 모양이다.
 * - `readonly`: 답할 수 없는 자리(보관함 대화, 이전 버전). 기한과 상태를 보지 않고 단계 목록만 보인다(spec REQ16)
 * - `folded`: 시작하지 않고 접혔거나 기한이 지났다. 「시작하지 않았어요」 한 줄이다(spec REQ9)
 * - `started`: 실행 대기열에 들어간 계획이다
 * - `open`: 시작 전이고 단추를 누를 수 있다
 */
export type PlanLook = "readonly" | "folded" | "started" | "open";

/** 카드의 모양을 정한다. `now` 는 서버 시각(밀리초)이다 */
export function planLook(
  plan: Pick<WorkPlan, "state" | "expiresAt">,
  readonly: boolean,
  now: number,
): PlanLook {
  if (readonly) return "readonly";
  if (plan.state === "STARTED") return "started";
  if (plan.state === "UNSTARTED" || plan.state === "EXPIRED") return "folded";
  const deadline = planDeadline(plan);
  if (deadline !== null && now >= deadline) return "folded";
  return "open";
}

/** 접히는 시각(밀리초)이다. 읽지 못하면 null 이다 */
export function planDeadline(plan: Pick<WorkPlan, "expiresAt">): number | null {
  const at = Date.parse(plan.expiresAt);
  return Number.isNaN(at) ? null : at;
}

/**
 * 하루 한도가 채워지는 때(서비스 시간대의 다음 0시)까지 남지 않고 접히는 계획인가. 그런 계획은 채워진 뒤에 누를 수 없다. `now` 는 서버
 * 시각(밀리초)이다
 */
export function planExpiresBeforeReset(
  plan: Pick<WorkPlan, "expiresAt">,
  now: number,
): boolean {
  const deadline = planDeadline(plan);
  if (deadline === null) return false;
  const today = serviceLocalDateTime(new Date(now)).slice(0, 10);
  const nextDay = Date.parse(`${today}T00:00:00Z`) + 24 * 60 * 60 * 1000;
  return deadline <= Date.parse(serviceWallTimeToIso(nextDay));
}

/**
 * 그 질문에 고른 값이다. 질문 키는 비서가 정한 글이라 `constructor` 같은 이름일 수 있어 객체 자신의 글 값만 읽는다. 없으면 `undefined` 다
 */
export function choiceOf(
  choices: PlanChoices,
  key: string,
): string | undefined {
  const value: unknown = Object.hasOwn(choices, key) ? choices[key] : undefined;
  return typeof value === "string" ? value : undefined;
}

/** 지금 질문들에 해당하는 고른 값이다. 앞뒤 공백을 지우고 빈 값은 뺀다. 질문 키가 객체의 상속 이름과 겹쳐도 자기 칸으로 둔다 */
export function currentChoices(
  questions: readonly WorkPlanQuestion[],
  choices: PlanChoices,
): Record<string, string> {
  const picked: [string, string][] = [];
  for (const question of questions) {
    const value = choiceOf(choices, question.key)?.trim() ?? "";
    if (value !== "")
      picked.push([question.key, value.slice(0, PLAN_CHOICE_MAX)]);
  }
  return Object.fromEntries(picked);
}

/** 질문마다 값이 정해졌는가. 정해져야 「조건 보내기」 를 누를 수 있다(spec REQ6) */
export function planReady(
  questions: readonly WorkPlanQuestion[],
  choices: PlanChoices,
): boolean {
  const picked = currentChoices(questions, choices);
  return questions.every(
    (question) => choiceOf(picked, question.key) !== undefined,
  );
}

/**
 * 「고칠게요」 로 함께 보낼 고르던 조건이다. 질문 순서대로 이름표와 값이고, 고르지 않은 질문은 뺀다. 이름표는 서버 상한(40자)에 맞춘다
 * (design 「계획 고치기」)
 */
export function planChoiceList(
  questions: readonly WorkPlanQuestion[],
  choices: PlanChoices,
): PlanChoice[] {
  const picked = currentChoices(questions, choices);
  return questions.flatMap((question) => {
    const value = choiceOf(picked, question.key);
    return value === undefined
      ? []
      : [{ label: question.label.slice(0, 40), value }];
  });
}

/** 그 값이 질문의 칩 가운데 하나인가. 아니면 직접 입력한 값이다 */
export function isChipValue(
  question: Pick<WorkPlanQuestion, "chips">,
  value: string | undefined,
): boolean {
  return value !== undefined && question.chips.includes(value);
}

/** 카드 응답의 `plan` 을 계약대로 읽는다. 모양이 틀리면 null 이다 */
export function safeWorkPlan(value: unknown): WorkPlan | null {
  if (!value || typeof value !== "object" || Array.isArray(value)) return null;
  const row = value as Record<string, unknown>;
  const state = row.state as WorkPlanState;
  if (
    !PLAN_STATES.includes(state) ||
    typeof row.plannedAt !== "string" ||
    typeof row.expiresAt !== "string"
  )
    return null;
  const steps = list(row.steps).flatMap((item) => {
    const step = safeStep(item);
    return step ? [step] : [];
  });
  if (steps.length === 0) return null;
  return {
    state,
    plannedAt: row.plannedAt,
    expiresAt: row.expiresAt,
    questions: list(row.questions).flatMap((item) => {
      const question = safeQuestion(item);
      return question ? [question] : [];
    }),
    known: list(row.known).filter(
      (text): text is string => typeof text === "string" && text.trim() !== "",
    ),
    steps,
  };
}

function list(value: unknown): unknown[] {
  return Array.isArray(value) ? value : [];
}

function safeQuestion(value: unknown): WorkPlanQuestion | null {
  if (!value || typeof value !== "object" || Array.isArray(value)) return null;
  const { key, label, chips } = value as Record<string, unknown>;
  if (typeof key !== "string" || key === "" || typeof label !== "string")
    return null;
  return {
    key,
    label,
    chips: list(chips).filter(
      (chip): chip is string => typeof chip === "string" && chip.trim() !== "",
    ),
  };
}

function safeStep(value: unknown): WorkPlanStep | null {
  if (!value || typeof value !== "object" || Array.isArray(value)) return null;
  const { subtaskId, name, summary } = value as Record<string, unknown>;
  if (typeof subtaskId !== "number" || typeof name !== "string") return null;
  return {
    subtaskId,
    name,
    summary:
      typeof summary === "string" && summary.trim() !== "" ? summary : null,
  };
}

/** 시작 요청 본문이다. 서버의 `StartWorkPlanRequest` 와 같은 모양이다 */
export type StartPlanBody = {
  plannedAt: string;
  choices: Record<string, string>;
};

/**
 * 시작 라우트가 받은 본문을 계약대로 읽는다. `plannedAt` 은 글이어야 하고, `choices` 는 3개까지의 글 값이며 값마다 100자까지다.
 * 어긋나면 null 이다
 */
export function safeStartBody(value: unknown): StartPlanBody | null {
  if (!value || typeof value !== "object" || Array.isArray(value)) return null;
  const { plannedAt, choices } = value as Record<string, unknown>;
  if (typeof plannedAt !== "string" || Number.isNaN(Date.parse(plannedAt)))
    return null;
  if (choices === undefined) return { plannedAt, choices: {} };
  if (!choices || typeof choices !== "object" || Array.isArray(choices))
    return null;
  const entries = Object.entries(choices as Record<string, unknown>);
  if (
    entries.length > 3 ||
    entries.some(
      ([, text]) => typeof text !== "string" || text.length > PLAN_CHOICE_MAX,
    )
  )
    return null;
  return {
    plannedAt,
    choices: Object.fromEntries(entries) as Record<string, string>,
  };
}

/**
 * 보내기와 대기 저장 라우트가 받은 `planChoices` 를 계약대로 읽는다. 3개까지이고 이름표는 40자, 값은 100자까지다. 칸이 없으면
 * `undefined`, 모양이 틀리면 null 이다
 */
export function safePlanChoices(
  value: unknown,
): PlanChoice[] | null | undefined {
  if (value === undefined || value === null) return undefined;
  if (!Array.isArray(value) || value.length > 3) return null;
  const rows: PlanChoice[] = [];
  for (const item of value) {
    if (!item || typeof item !== "object" || Array.isArray(item)) return null;
    const { label, value: text } = item as Record<string, unknown>;
    if (
      typeof label !== "string" ||
      typeof text !== "string" ||
      label.length > 40 ||
      text.length > PLAN_CHOICE_MAX
    )
      return null;
    rows.push({ label, value: text });
  }
  return rows;
}

/** 보내기와 대기 저장 라우트가 받은 `planWorkId` 를 읽는다. 칸이 없으면 `undefined`, 양의 정수가 아니면 null 이다 */
export function safePlanWorkId(value: unknown): number | null | undefined {
  if (value === undefined || value === null) return undefined;
  return Number.isSafeInteger(value) && (value as number) > 0
    ? (value as number)
    : null;
}

type S = components["schemas"];

/** 위 화면 타입이 계약의 계획 카드 칸을 모두 받는지 타입 검사가 본다 */
export const WORK_PLAN_CONTRACT_FIELDS: [
  ContractFieldsCovered<NonNullable<S["WorkPlanCard"]>, WorkPlan>,
  ContractFieldsCovered<S["WorkPlanQuestion"], WorkPlanQuestion>,
  ContractFieldsCovered<S["WorkPlanStep"], WorkPlanStep>,
] = [{}, {}, {}];
