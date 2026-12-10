/**
 * 일 카드 결과 보기의 값과 셈이다. 맡은 에이전트가 `agent_report` 로 남긴 줄의 보고로만 그린다(docs/features/agent/multi-task-card/spec.md 의
 * REQ11, REQ12, DECISION40). 보고의 모양은 같은 기능 design.md 의 「카드 응답에 더하는 칸」 이 갖는다.
 * Node 테스트가 읽는 런타임 모듈이라 상대 import 를 쓴다(rule-59).
 */
import type { components } from "@/lib/contracts/generated/control-plane";
import type { ContractFieldsCovered, SameValues } from "@/lib/contract-fields";
import {
  toolLabel,
  type ConnectorToolName,
} from "../../packages/shared/src/lib/tool-label.ts";

/** 일 종류 코드다. 서버의 `SubtaskReport.KINDS` 와 같다. 모르는 값은 서버가 버려 null 로 온다(spec DECISION39) */
export type WorkKind =
  | "profile"
  | "resume"
  | "shopping"
  | "ledger"
  | "schedule"
  | "research";

const KINDS: readonly WorkKind[] = [
  "profile",
  "resume",
  "shopping",
  "ledger",
  "schedule",
  "research",
];

/** 칸 상태다. 반영함, 기다림, 아직이다(spec DECISION47) */
export type ReportFieldState = "applied" | "waiting" | "not_yet";

const FIELD_STATES: readonly ReportFieldState[] = [
  "applied",
  "waiting",
  "not_yet",
];

/**
 * 단계 종류 코드다. 값과 뜻은 docs/features/connectors/purchase-flow/design.md 의 「구매 단계 계약」 이 갖는다. 화면은 플러그인 카드를 놓을
 * 단계를 고르는 데만 쓴다. 모르는 값은 서버가 null 로 준다
 */
export type StageKind =
  | "find"
  | "pick"
  | "options"
  | "seller"
  | "checkout"
  | "review"
  | "approve"
  | "result";

const STAGES: readonly StageKind[] = [
  "find",
  "pick",
  "options",
  "seller",
  "checkout",
  "review",
  "approve",
  "result",
];

/** 바꾼 칸 하나다. 가린 칸은 `before`, `after` 가 null 이고 `sensitive` 가 참이다(spec DECISION44) */
export type ReportField = {
  name: string;
  before: string | null;
  after: string | null;
  state: ReportFieldState;
  waitLabel: string | null;
  sensitive: boolean;
  /** 이 칸의 단계 종류다. 단계 보고가 아니거나 모르는 값이면 null 이다 */
  stage: StageKind | null;
};

/** 줄의 마지막 보고다. 모든 글은 모델이 쓴 것이라 평문으로만 그린다 */
export type WorkReport = {
  kind: WorkKind | null;
  basis: string | null;
  summary: string | null;
  fields: ReportField[];
  nextAction: { label: string; url: string } | null;
  view: { site: string | null; url: string } | null;
  /** 칸이 차례로 하는 단계다. 참이면 칸 목록 대신 단계 보기로 그린다(multi-task-card design 「플러그인 카드 기다림과 단계 보기」) */
  steps: boolean;
};

/** 작업 과정의 줄 하나다. 서버의 `SubtaskStepView` 와 같다 */
export type SubtaskStep = {
  toolName: string;
  connector: ConnectorToolName | null;
  purpose: string | null;
  detail: string | null;
  failed: boolean;
  blocked: boolean;
};

/** 작업 과정 읽기의 답이다. 300줄을 넘으면 `truncated` 가 참이다 */
export type SubtaskSteps = { steps: SubtaskStep[]; truncated: boolean };

/** 결과 보기의 행동 단추 하나다. 새 탭으로 연다 */
export type ReportLink = { key: "next" | "view"; text: string; url: string };

/** 알약의 글과 의미 색이다. 색은 칸 상태가 정한다(spec 「결과 보기」 표) */
export type FieldPill = {
  text: string;
  variant: "success" | "warning" | "outline";
};

const text = (value: unknown): string | null =>
  typeof value === "string" && value.trim() !== "" ? value.trim() : null;

const record = (value: unknown): Record<string, unknown> | null =>
  value && typeof value === "object" && !Array.isArray(value)
    ? (value as Record<string, unknown>)
    : null;

/** 화면이 여는 주소인가. 서버가 이미 `https` 만 남기지만 화면도 다른 형식은 열지 않는다(spec DECISION50) */
export function httpsUrl(value: unknown): string | null {
  if (typeof value !== "string") return null;
  try {
    return new URL(value).protocol === "https:" ? value : null;
  } catch {
    return null;
  }
}

/** 줄의 보고를 계약대로 읽는다. 모양이 틀리면 null 이라 그 줄은 보고 없는 줄로 보인다(spec DECISION45) */
export function safeWorkReport(value: unknown): WorkReport | null {
  const row = record(value);
  if (row === null || !Array.isArray(row.fields)) return null;
  const fields: ReportField[] = [];
  for (const raw of row.fields) {
    const field = safeField(raw);
    if (field === null) return null;
    fields.push(field);
  }
  const kind = row.kind as WorkKind;
  const next = record(row.nextAction);
  const view = record(row.view);
  const nextUrl = httpsUrl(next?.url);
  const nextLabel = text(next?.label);
  const viewUrl = httpsUrl(view?.url);
  return {
    kind: KINDS.includes(kind) ? kind : null,
    basis: text(row.basis),
    summary: text(row.summary),
    fields,
    nextAction:
      nextUrl !== null && nextLabel !== null
        ? { label: nextLabel, url: nextUrl }
        : null,
    view: viewUrl !== null ? { site: text(view?.site), url: viewUrl } : null,
    steps: row.steps === true,
  };
}

function safeField(value: unknown): ReportField | null {
  const row = record(value);
  const state = row?.state as ReportFieldState;
  if (row === null || text(row.name) === null || !FIELD_STATES.includes(state))
    return null;
  const sensitive = row.sensitive === true;
  return {
    name: text(row.name) as string,
    // 가린 칸은 서버가 값을 버렸지만, 값이 와도 그리지 않는다.
    before: sensitive ? null : text(row.before),
    after: sensitive ? null : text(row.after),
    state,
    waitLabel: text(row.waitLabel),
    sensitive,
    stage: STAGES.includes(row.stage as StageKind)
      ? (row.stage as StageKind)
      : null,
  };
}

/** 작업 과정 읽기의 답을 계약대로 읽는다. 모양이 틀린 줄은 버리고, 답 자체가 틀리면 null 이다 */
export function safeSubtaskSteps(value: unknown): SubtaskSteps | null {
  const row = record(value);
  if (row === null || !Array.isArray(row.steps)) return null;
  const steps = row.steps.flatMap((raw): SubtaskStep[] => {
    const step = record(raw);
    if (step === null || typeof step.toolName !== "string") return [];
    const connector = record(step.connector);
    return [
      {
        toolName: step.toolName,
        connector:
          connector !== null && typeof connector.service === "string"
            ? { service: connector.service, title: text(connector.title) }
            : null,
        purpose: text(step.purpose),
        detail: text(step.detail),
        failed: step.failed === true,
        blocked: step.blocked === true,
      },
    ];
  });
  return { steps, truncated: row.truncated === true };
}

/** 부제의 칸 셈이다. 바꾼 칸이 없으면 null 이다(spec DECISION52) */
export function reportFieldCountText(report: WorkReport): string | null {
  if (report.fields.length === 0) return null;
  const applied = report.fields.filter(
    (field) => field.state === "applied",
  ).length;
  return `${report.fields.length}칸 가운데 ${applied}칸 반영`;
}

/** 칸의 알약이다. 기다림은 맡은 에이전트가 적은 글, 없으면 「기다림」 이다(spec DECISION47) */
export function fieldPill(
  field: Pick<ReportField, "state" | "waitLabel">,
): FieldPill {
  const pills: Record<ReportFieldState, FieldPill> = {
    applied: { text: "반영함", variant: "success" },
    waiting: { text: field.waitLabel ?? "기다림", variant: "warning" },
    not_yet: { text: "아직", variant: "outline" },
  };
  return pills[field.state];
}

/** 반영하지 않은 칸이 남았는가. 여러 줄 카드에서 이런 줄은 끝나도 펼친 채 둔다(spec DECISION53) */
export function reportPending(report: WorkReport): boolean {
  return report.fields.some((field) => field.state !== "applied");
}

/**
 * 행동 단추다. 다음에 사람이 할 일과 사이트에서 보기 순이다. 글과 주소는 모두 보고에서 오고 사이트 이름으로 만들지 않는다(spec DECISION50).
 */
export function reportLinks(report: WorkReport): ReportLink[] {
  const links: ReportLink[] = [];
  if (report.nextAction)
    links.push({
      key: "next",
      text: report.nextAction.label,
      url: report.nextAction.url,
    });
  if (report.view)
    links.push({
      key: "view",
      text: `${report.view.site ?? "사이트"}에서 보기`,
      url: report.view.url,
    });
  return links;
}

/**
 * 일 카드 머리의 지난 시간이다. 1분 안은 「방금 맡김」, 60분 안은 「N분째」, 넘으면 「N시간 M분째」 다(spec DECISION56). 시각을 읽지
 * 못하면 null 이다. 일이 아닌 카드는 지금 `taskElapsedText` 그대로다(spec DECISION51).
 */
export function workElapsedText(startedAt: string, now: number): string | null {
  const started = Date.parse(startedAt);
  if (Number.isNaN(started)) return null;
  const minutes = Math.max(0, Math.floor((now - started) / 60_000));
  if (minutes < 1) return "방금 맡김";
  if (minutes < 60) return `${minutes}분째`;
  const rest = minutes % 60;
  return `${Math.floor(minutes / 60)}시간 ${rest}분째`;
}

/** 작업 과정 한 줄의 글이다. 맡은 에이전트가 적은 목적이 있으면 그것이고, 없으면 지금 도구 문구다(spec REQ12, DECISION38) */
export function stepText(step: SubtaskStep): string {
  return step.purpose ?? toolLabel(step.toolName, false, step.connector);
}

type S = components["schemas"];

/** 위 화면 타입이 계약의 하위 작업 보고와 작업 과정 칸을 모두 받는지, 칸 상태가 계약 값과 같은지 타입 검사가 본다 */
export const WORK_REPORT_CONTRACT_FIELDS: [
  ContractFieldsCovered<NonNullable<S["SubtaskReportView"]>, WorkReport>,
  ContractFieldsCovered<S["SubtaskReportField"], ReportField>,
  ContractFieldsCovered<S["SubtaskStepsView"], SubtaskSteps>,
  ContractFieldsCovered<S["SubtaskStepView"], SubtaskStep>,
  SameValues<S["SubtaskReportFieldState"], ReportFieldState>,
] = [{}, {}, {}, {}, true];
