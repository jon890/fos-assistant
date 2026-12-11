import type { AgentLabel } from "./delegation.ts";
import { labelIdentity, taskHeadText } from "./delegation.ts";
import { refusalText, type ChatPlace } from "./finished-work.ts";
import { RETRY_ENTRY_PARAM } from "./notification.ts";
import { taskProgressLine, type TaskProgress } from "./task-progress.ts";
import { subtaskStateText, type SubtaskLineState } from "./work-card.ts";

/**
 * 「할 일」 보드의 대기와 진행 중 작업이다. 응답 계약은 `contracts/control-plane/agent.yaml` 의 `WorkTreeView`, 칸의 뜻과 화면 글은
 * docs/features/agent/work-tree/design.md 의 「작업 하나의 모양」, 「지금 단계」, 「보드 화면(PR2)」 이 갖는다. 다시 시도 글은 같은 문서의
 * 「실행하지 못한 승인」 이 갖는다.
 *
 * <p>단위 테스트가 `node --test` 로 직접 읽으므로 그림 부품을 import 하지 않는다(rule-59).
 */

export type WorkTreeKind =
  | "TASK"
  | "FOLLOW_UP"
  | "APPROVAL"
  | "HANDOFF"
  | "ASK";
export type WorkTreeColumn = "WAITING" | "RUNNING";
export type WorkTreeWait = "APPROVAL" | "ASK" | "HANDOFF" | "FOLLOW_UP";
export type WorkTreeStepKind = "APPROVAL" | "HANDOFF" | "SUBTASK" | "QUESTION";

export type WorkTreeNow = {
  wait: WorkTreeWait | null;
  need: string | null;
  label: string | null;
  progress: TaskProgress | null;
  done: number | null;
  total: number | null;
  dueAt: string | null;
  refusal: string | null;
  retry: boolean;
};

export type WorkTreeStep = {
  kind: WorkTreeStepKind;
  title: string | null;
  text: string | null;
  state: string | null;
  need: string | null;
  agent: AgentLabel | null;
  actionId: string | null;
  refusal: string | null;
  retry: boolean;
  question: string | null;
  answered: boolean;
};

export type WorkTreeFile = {
  id: number;
  title: string | null;
  path: string;
  type: "HTML" | "IMAGE" | "FILE";
  deleted: boolean;
};

export type WorkTreeItem = {
  key: string;
  kind: WorkTreeKind;
  column: WorkTreeColumn;
  title: string | null;
  agent: AgentLabel | null;
  changedAt: string | null;
  now: WorkTreeNow;
  steps: WorkTreeStep[];
  chat: ChatPlace | null;
  elsewhere: boolean;
  ended: boolean;
  files: WorkTreeFile[];
};

export type WorkTreeView = {
  waiting: WorkTreeItem[];
  running: WorkTreeItem[];
};

/** 까닭 코드가 정책이 막은 것이다. 이 승인은 「다시 시도」 없이 「닫기」 만 있다 */
export const POLICY_DENIED = "policy_denied";
/** 가려진 글로 막힌 승인이다. 다시 시도 글 끝에 「가려지는 내용 없이」 를 붙인다 */
const HIDDEN_ARGS = "hidden_args";

/** 넘기기 단계마다 기다리는 카드의 화면 이름이다(설계 「기다리는 카드 종류의 화면 이름」) */
function handoffKind(need: string | null): string {
  if (need === "login" || need === "simple_auth") return "로그인할 일";
  if (need === "connection") return "연결할 일";
  return "내 브라우저에서 할 일";
}

/** 카드 머리의 종류 이름이다. 진행 중 승인과 실행하지 못한 승인은 사람이 이미 승인한 일이라 「승인한 일」 이다 */
export function kindLabel(item: WorkTreeItem): string {
  switch (item.kind) {
    case "TASK":
      return "맡긴 일";
    case "FOLLOW_UP":
      return "할 일";
    case "APPROVAL":
      return item.column === "RUNNING" || item.now.refusal !== null
        ? "승인한 일"
        : "승인할 일";
    case "HANDOFF":
      return handoffKind(item.now.need);
    case "ASK":
      return "답할 질문";
  }
}

/** 카드 제목이다. 맡긴 일 카드에 이름이 없으면 대화 카드의 머리 글을 쓴다. 제목은 모델이 쓴 글일 수 있어 평문으로만 그린다 */
export function itemTitle(item: WorkTreeItem): string {
  const title = item.title?.trim();
  if (title) return title;
  if (item.kind === "TASK") return taskHeadText(item.agent);
  return kindLabel(item);
}

function waitText(wait: WorkTreeWait, need: string | null): string {
  switch (wait) {
    case "APPROVAL":
      return "승인을 기다려요";
    case "ASK":
      return "답을 기다려요";
    case "HANDOFF":
      if (need === "login" || need === "simple_auth")
        return "로그인을 기다려요";
      if (need === "connection") return "연결을 기다려요";
      return "내 브라우저에서 할 일을 기다려요";
    case "FOLLOW_UP":
      return "챙길 차례예요";
  }
}

/**
 * 카드에 보일 지금 단계 한 줄이다(설계 「지금 단계」 의 화면 글). 실행하지 못한 승인은 까닭 글, 사람을 기다리면 무엇을 기다리는지, 진행 중이면
 * 맡긴 일 카드의 진행 줄과 같은 글이다. 큰 작업은 앞에 「N개 중 M개 끝남」 을 붙인다. 맡긴 일 안에서 기다리는 것은 그 이름을 붙인다.
 */
export function nowText(item: WorkTreeItem): string {
  const now = item.now;
  const label = item.kind === "TASK" ? now.label?.trim() || null : null;
  let text: string;
  if (now.refusal !== null) text = refusalText(now.refusal);
  else if (now.wait !== null) text = waitText(now.wait, now.need);
  else if (item.kind === "APPROVAL") text = "실행하고 있어요";
  else text = taskProgressLine(now.progress)?.text ?? "하는 중이에요";
  if (label && (now.refusal !== null || now.wait !== null))
    text = `${label}: ${text}`;
  if (now.total !== null && now.done !== null)
    text = `${now.total}개 중 ${now.done}개 끝남 · ${text}`;
  return text;
}

const APPROVAL_STATE_TEXT: Record<string, string> = {
  PENDING: "승인을 기다려요",
  WAITING: "내 브라우저에서 할 일을 기다려요",
  UNKNOWN: "결과를 모르겠어요",
  EXECUTING: "실행하고 있어요",
  SUCCEEDED: "했어요",
  FAILED: "실패했어요",
  REJECTED: "그만뒀어요",
  EXPIRED: "기한이 지났어요",
};

const SUBTASK_STATES = new Set<string>([
  "RUNNING",
  "QUEUED",
  "WAITING_PREVIOUS",
  "BROWSER_WAIT",
  "NEEDS_ACTION",
  "SUCCEEDED",
  "FAILED",
  "SKIPPED",
  "STOPPED",
]);

function stepState(step: WorkTreeStep): string | null {
  if (step.refusal !== null) return refusalText(step.refusal);
  switch (step.kind) {
    case "APPROVAL":
      return step.state === null
        ? null
        : (APPROVAL_STATE_TEXT[step.state] ?? null);
    case "HANDOFF":
      return step.state === "CLOSED"
        ? "끝났어요"
        : waitText("HANDOFF", step.need);
    case "SUBTASK":
      return step.state !== null && SUBTASK_STATES.has(step.state)
        ? subtaskStateText({
            state: step.state as SubtaskLineState,
            progress: null,
          })
        : null;
    case "QUESTION":
      return step.answered ? "답했어요" : "답을 기다려요";
  }
}

/**
 * 펼친 카드의 단계 한 줄이다. 「이름 · 상태」 이고 하위 작업은 맡은 에이전트 이름을 앞에 붙인다. 하위 작업의 마지막 보고와 질문 글은
 * `stepDetail` 이 따로 준다. 이름이 없는 줄은 「N번째」 로 부른다.
 */
export function stepText(step: WorkTreeStep, index: number): string {
  const name =
    step.kind === "QUESTION"
      ? step.title?.trim() || "질문"
      : step.title?.trim() || `${index + 1}번째`;
  const head =
    step.kind === "SUBTASK" && step.agent
      ? `${labelIdentity(step.agent).name} · ${name}`
      : name;
  const state = stepState(step);
  return state ? `${head} · ${state}` : head;
}

/** 단계 아래 한 줄이다. 하위 작업은 마지막 보고, 질문은 질문 글, 하위 작업이 올린 질문은 그 첫 질문이다 */
export function stepDetail(step: WorkTreeStep): string | null {
  const text = step.text?.trim() || null;
  const question = step.question?.trim() || null;
  if (step.kind === "SUBTASK") return question ? `질문: ${question}` : text;
  return text;
}

/**
 * 완료 열에 있는 열쇠를 대기와 진행 중에서 뺀다. 두 API 를 읽는 사이에 상태가 바뀌면 같은 일이 두 열에 올 수 있어 완료 열 것만 그린다
 * (설계 「실패와 일관성」).
 */
export function withoutFinished(
  items: WorkTreeItem[],
  finishedKeys: ReadonlySet<string>,
): WorkTreeItem[] {
  return items.filter((item) => !finishedKeys.has(item.key));
}

/** 다시 시도와 닫기의 대상이다. 승인 작업이면 `step` 이 묶음의 그 건이거나 null, 맡긴 일이면 실패가 든 단계다 */
export type RetryTarget = {
  item: WorkTreeItem;
  step: WorkTreeStep | null;
  actionId: string;
  refusal: string;
  retry: boolean;
};

/** 승인 작업 열쇠의 공개 번호다. `approval:<번호>`, `approvals:<첫 줄 번호>` */
function approvalKeyId(key: string): string | null {
  const match = /^approvals?:(.+)$/.exec(key);
  return match ? match[1] : null;
}

/**
 * 실행하지 못한 승인 하나가 든 대기 작업을 찾는다. 승인 묶음은 단계의 `actionId`, 한 건은 열쇠의 번호로 찾고, 맡긴 일은 실패가 든 단계로
 * 찾는다. 다시 시도할 수 있는지는 서버가 준 `retry` 를 쓰고 웹에서 규칙을 다시 만들지 않는다. 찾지 못하면 null 이다.
 */
export function findRetryTarget(
  view: WorkTreeView,
  actionId: string,
): RetryTarget | null {
  for (const item of [...view.waiting, ...view.running]) {
    const step =
      item.steps.find(
        (row) => row.actionId === actionId && row.refusal !== null,
      ) ?? null;
    if (step) {
      // 승인 묶음의 건은 그 건의 retry 를, 맡긴 일의 단계는 그 단계의 retry 를 쓴다.
      return {
        item,
        step,
        actionId,
        refusal: step.refusal as string,
        retry: step.retry,
      };
    }
    if (
      item.kind === "APPROVAL" &&
      approvalKeyId(item.key) === actionId &&
      item.now.refusal !== null
    )
      return {
        item,
        step: null,
        actionId,
        refusal: item.now.refusal,
        retry: item.now.retry,
      };
  }
  return null;
}

/** 다시 시도 글에 쓸 승인 줄 정보다. 대화의 승인 목록에서 읽고, 없으면 작업 트리의 이름으로 대신한다 */
export type RetryAction = {
  title: string | null;
  target: string | null;
};

function quoted(text: string | null, fallback: string): string {
  return `"${text?.trim() || fallback}"`;
}

/**
 * 「다시 시도」 가 기본 대화에 보낼 사람 글이다(설계 「실행하지 못한 승인」 의 「다시 시도」 와 「맡긴 일 카드 안의 실행하지 못한 승인」).
 *
 * <ul>
 *   <li>승인 작업: `실행하지 못한 "<승인 제목>"(<대상>)을 다시 해 줘`
 *   <li>맡긴 일이 열려 있다: `"<일 이름>" 의 "<하위 작업 이름>" 을 다시 해 줘. "<승인 제목>" 을 실행하지 못했어`
 *   <li>맡긴 일이 끝났다(`ended`): `<맡은 에이전트 이름>에게 "<하위 작업 이름>" 을 다시 맡겨 줘. "<승인 제목>" 을 실행하지 못했어`
 * </ul>
 *
 * 가려진 글로 막혔으면 끝에 「가려지는 내용 없이」 를 붙인다. 같은 인자로 다시 부르면 같은 자리에서 막히기 때문이다.
 */
export function retryText(target: RetryTarget, action: RetryAction): string {
  const { item, step } = target;
  const suffix = target.refusal === HIDDEN_ARGS ? " 가려지는 내용 없이" : "";
  if (item.kind === "TASK") {
    // 맡긴 일 하나는 하위 작업이 하나라 그 일 이름이 하위 작업 이름이다. 승인 단계면 단계 이름이 승인 제목이다.
    const subtask = step?.kind === "SUBTASK" ? step.title : itemTitle(item);
    const approval =
      action.title ?? (step?.kind === "APPROVAL" ? step.title : null);
    const failed = `${quoted(approval, "승인")} 을 실행하지 못했어`;
    if (item.ended) {
      const agent = labelIdentity(step?.agent ?? item.agent).name;
      return `${agent}에게 ${quoted(subtask, "그 일")} 을 다시 맡겨 줘. ${failed}${suffix}`;
    }
    return `${quoted(itemTitle(item), "그 일")} 의 ${quoted(subtask, "그 일")} 을 다시 해 줘. ${failed}${suffix}`;
  }
  const title = action.title ?? item.now.label ?? item.title;
  const object = action.target ?? (step ? step.title : null);
  const where = object?.trim() ? `(${object.trim()})` : "";
  return `실행하지 못한 ${quoted(title, "승인")}${where}을 다시 해 줘${suffix}`;
}

/** 보드 카드의 「다시 시도」 주소다. 홈이 기본 대화로 넘기며 값을 옮기고, 대화 화면이 처음 읽기를 마친 뒤 한 번 보낸다 */
export function retryHref(actionId: string): string {
  return `/?${RETRY_ENTRY_PARAM}=${encodeURIComponent(actionId)}`;
}

/** 카드에 든 실행하지 못한 승인 하나다. 보드 카드가 줄마다 「다시 시도」 와 「닫기」 를 둔다 */
export type FailedApproval = {
  actionId: string;
  refusal: string;
  retry: boolean;
  /** 묶음이나 맡긴 일 안이면 그 단계 이름이다. 승인 한 건이면 null 이다 */
  label: string | null;
};

/** 카드에 든 확인하지 않은 실행하지 못한 승인이다. 단계에 있으면 단계마다, 승인 한 건이면 그 작업 하나다 */
export function failedApprovals(item: WorkTreeItem): FailedApproval[] {
  const steps = item.steps.flatMap((step) =>
    step.refusal !== null && step.actionId !== null
      ? [
          {
            actionId: step.actionId,
            refusal: step.refusal,
            retry: step.retry,
            label: step.title,
          },
        ]
      : [],
  );
  if (steps.length > 0) return steps;
  const id = item.kind === "APPROVAL" ? approvalKeyId(item.key) : null;
  return id !== null && item.now.refusal !== null
    ? [
        {
          actionId: id,
          refusal: item.now.refusal,
          retry: item.now.retry,
          label: null,
        },
      ]
    : [];
}
