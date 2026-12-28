import { formatAmount, formatElapsed } from "@fos/shared/lib/format.ts";
import type { components } from "@fos/shared/contracts/control-plane";
import { causeText, difference, evalDuration } from "./eval-overview.ts";
import {
  EVAL_ITEM_STATUS_LABELS,
  evalReasonLabel,
  type EvalBundleResult,
  type EvalItem,
  type QualityEval,
} from "./quality-api.ts";

type EvalPreviousResult = components["schemas"]["EvalPreviousResult"];
type TurnTrace = components["schemas"]["TurnTrace"];
type Variant = "success" | "destructive" | "info" | "warning" | "outline";
type StatusLabel = { label: string; variant: Variant };

const STATUS: Record<QualityEval["status"], StatusLabel> = {
  PASSED: { label: "통과", variant: "success" },
  FAILED: { label: "실패", variant: "destructive" },
  RUNNING: { label: "평가 중", variant: "info" },
};

/** 평가 하나의 결과 이름이다. 통과하지 못한 문항이 모두 평가 비서의 Control Plane 연결이 없던 것이면 「환경 오류」 다. */
export function evalStatus(
  evaluation: Pick<QualityEval, "status" | "environmentError">,
): StatusLabel {
  return evaluation.status === "FAILED" && evaluation.environmentError
    ? { label: "환경 오류", variant: "warning" }
    : STATUS[evaluation.status];
}

export const EVAL_BUNDLE_STATUS: Record<
  NonNullable<EvalBundleResult["status"]>,
  StatusLabel
> = {
  PASSED: { label: "통과", variant: "success" },
  FAILED: { label: "미달", variant: "destructive" },
  PENDING_COMPARE: { label: "사람 비교 대기", variant: "info" },
  EXTERNAL: { label: "밖에서 채점", variant: "info" },
};

export const EVAL_ITEM_VARIANTS: Record<EvalItem["status"], Variant> = {
  PASSED: "success",
  FAILED: "destructive",
  TIMED_OUT: "destructive",
  RUNNING: "info",
  SKIPPED: "outline",
};

export const EVAL_TRIGGERS: Record<QualityEval["trigger"], string> = {
  ADMIN: "지금 돌리기",
  PIPELINE: "배포",
};

/** 차례에서 마지막으로 하던 일의 이름과, 그 일을 하다 멈췄다는 글이다. */
const STEPS: Record<TurnTrace["step"], { label: string; stopped: string }> = {
  PREPARE: { label: "준비", stopped: "준비하다 멈췄어요" },
  ACTION: { label: "화면 단추 누르기", stopped: "화면 단추를 누르다 멈췄어요" },
  ANSWER: { label: "답 기다리기", stopped: "답을 기다리다 멈췄어요" },
  DELEGATED: {
    label: "맡긴 일 기다리기",
    stopped: "맡긴 일을 기다리다 멈췄어요",
  },
  CARD: {
    label: "승인이나 질문 카드",
    stopped: "승인이나 질문 카드를 다루다 멈췄어요",
  },
  JUDGE: {
    label: "답 판정",
    stopped: "모든 차례를 마친 뒤 답이 기대와 달랐어요",
  },
};

export const EVAL_TURN_STATES: Record<
  TurnTrace["state"],
  { label: string; variant: Variant }
> = {
  RUNNING: { label: "도는 중", variant: "info" },
  DONE: { label: "마침", variant: "success" },
  STOPPED: { label: "멈춤", variant: "destructive" },
};

export function turnStepLabel(turn: TurnTrace): string {
  return STEPS[turn.step].label;
}

/** 차례에 걸린 시간이다. 서버가 다시 떠 끊긴 차례는 언제 멈췄는지 몰라 「시간 모름」 이다. */
export function turnElapsed(turn: TurnTrace): string {
  if (turn.elapsedMs !== null) return formatElapsed(turn.elapsedMs);
  return turn.state === "RUNNING" ? "아직 도는 중" : "시간 모름";
}

/**
 * 통과하지 못한 문항이 어느 차례에서 무엇을 하다 멈췄는지다. 막히지 않은 문항이면 null 이다.
 *
 * <p>채점 모델이 답하지 못했거나 판정하다 서버가 다시 뜬 문항도 판정에서 멈춘 것으로 남는다. 그때는 비서의 답이 틀렸다고
 * 적지 않는다.
 */
export function stopText(
  item: Pick<EvalItem, "status" | "cause" | "turns">,
): string | null {
  if (item.status !== "FAILED" && item.status !== "TIMED_OUT") return null;
  const stopped = item.turns.find((turn) => turn.state === "STOPPED");
  if (stopped === undefined) return "멈춘 차례 기록 없음";
  if (stopped.step !== "JUDGE")
    return `${stopped.index}번째 차례에서 ${STEPS[stopped.step].stopped}`;
  return item.cause === "ANSWER"
    ? STEPS.JUDGE.stopped
    : "모든 차례를 마쳤지만 답을 판정하지 못했어요";
}

/** 도는 문항의 지금 차례와 하는 일이다. */
export function runningTurnText(item: Pick<EvalItem, "turns">): string {
  const turn = item.turns.find(({ state }) => state === "RUNNING");
  return turn === undefined
    ? "첫 차례를 시작하기 전"
    : `${turn.index}번째 차례 · ${turnStepLabel(turn)}`;
}

/** 문항 결과의 까닭과 어긴 규칙의 글이다. 남은 까닭이 없으면 null 이다. */
export function itemReason(
  item: Pick<EvalItem, "status" | "reasonCode" | "failures">,
): string | null {
  if (item.failures.length > 0)
    return [
      item.reasonCode === null ? null : evalReasonLabel(item.reasonCode),
      item.failures.join(", "),
    ]
      .filter(Boolean)
      .join(" · ");
  if (item.reasonCode !== null) return causeText(item.reasonCode, null);
  return item.status === "FAILED" || item.status === "TIMED_OUT"
    ? causeText(null, null)
    : null;
}

/** 문항에 걸린 시간이다. 보내지 못했거나 도중에 끊긴 문항은 서버에 0 으로 남아 0초가 아니라 「모름」 이다. */
export function itemElapsed(elapsedMs: number): string {
  return evalDuration(elapsedMs === 0 ? null : elapsedMs);
}

export type ItemChange = {
  status: string;
  elapsed: string;
  tokens: string;
  cost: string;
};

type Measured = {
  status: EvalItem["status"];
  elapsedMs: number;
  usage: EvalItem["usage"];
};

/** 같은 문항의 바로 앞 결과와의 차이다. 한쪽이라도 모르는 값은 0 으로 치지 않고 비교하지 않는다. */
export function itemChange(
  current: Measured,
  previous: EvalPreviousResult,
): ItemChange {
  const none = "지난번과 비교할 수 없어요";
  const { inputTokens, outputTokens, costMicros, currency } =
    current.usage ?? {};
  const before = EVAL_ITEM_STATUS_LABELS[previous.status];
  const now = EVAL_ITEM_STATUS_LABELS[current.status];
  return {
    status:
      previous.status === current.status
        ? `지난번과 같은 결과예요 (${now})`
        : `지난번 ${before} → 이번 ${now}`,
    elapsed:
      current.elapsedMs === 0 || previous.elapsedMs === 0
        ? none
        : difference(
            current.elapsedMs - previous.elapsedMs,
            evalDuration,
            "지난번",
          ),
    tokens:
      inputTokens === undefined ||
      outputTokens === undefined ||
      previous.inputTokens === null ||
      previous.outputTokens === null
        ? none
        : difference(
            inputTokens +
              outputTokens -
              previous.inputTokens -
              previous.outputTokens,
            (size) => size.toLocaleString("ko-KR"),
            "지난번",
          ),
    cost:
      costMicros === undefined ||
      costMicros === null ||
      previous.costMicros === null ||
      (currency ?? null) !== previous.currency
        ? none
        : difference(
            costMicros - previous.costMicros,
            (size) => formatAmount(size, previous.currency),
            "지난번",
          ),
  };
}

export type ModelTotal = {
  provider: string | null;
  model: string | null;
  judge: boolean;
  executions: number;
  inputTokens: number;
  outputTokens: number;
  costMicros: number | null;
  currency: string | null;
  /** 비용을 모르는 문항 수다. 화폐가 섞이면 센 문항 모두다 */
  costUnknown: number;
};

/**
 * 문항들이 쓴 양을 모델마다 더한다. 채점 모델은 같은 모델이라도 답한 모델과 섞지 않는다.
 *
 * <p>금액의 화폐는 문항 합계의 화폐와 같다(계약의 `ModelUsage`). 화폐가 섞이면 서버의 합계와 같이 더하지 않는다.
 */
export function modelTotals(
  items: readonly Pick<EvalItem, "usage" | "usageByModel">[],
): ModelTotal[] {
  const totals = new Map<string, ModelTotal & { counted: number }>();
  const currencies = new Set<string>();
  for (const item of items) {
    const currency = item.usage?.currency ?? null;
    if (currency !== null) currencies.add(currency);
    for (const usage of item.usageByModel) {
      const key = JSON.stringify([usage.judge, usage.provider, usage.model]);
      const sum = totals.get(key) ?? {
        provider: usage.provider,
        model: usage.model,
        judge: usage.judge,
        executions: 0,
        inputTokens: 0,
        outputTokens: 0,
        costMicros: null,
        currency: null,
        costUnknown: 0,
        counted: 0,
      };
      totals.set(key, {
        ...sum,
        executions: sum.executions + usage.executions,
        inputTokens: sum.inputTokens + usage.inputTokens,
        outputTokens: sum.outputTokens + usage.outputTokens,
        costMicros:
          usage.costMicros === null
            ? sum.costMicros
            : (sum.costMicros ?? 0) + usage.costMicros,
        costUnknown: sum.costUnknown + (usage.costMicros === null ? 1 : 0),
        counted: sum.counted + 1,
      });
    }
  }
  const [currency = null] = currencies;
  return [...totals.values()]
    .map(({ counted, ...total }) =>
      currencies.size > 1
        ? { ...total, costMicros: null, costUnknown: counted }
        : { ...total, currency },
    )
    .toSorted((left, right) => Number(left.judge) - Number(right.judge));
}

/** 배포된 어느 버전의 글로 돌았는지 찾지 못한 로컬 결과인가. 버전을 적기 전의 운영 결과에는 표시하지 않는다. */
export function versionUnknown(
  source: QualityEval["source"],
  item: Pick<EvalItem, "definitionVersion">,
): boolean {
  return source === "LOCAL" && item.definitionVersion === null;
}
