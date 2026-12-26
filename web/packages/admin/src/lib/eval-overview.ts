import { formatAmount, formatElapsed } from "@fos/shared/lib/format.ts";
import { recordedTierLabel } from "@fos/shared/lib/model-tiers.ts";
import { providerLabel } from "@fos/shared/lib/provider-label.ts";
import type { components } from "@fos/shared/contracts/control-plane";
import { evalReasonLabel } from "./quality-api.ts";

type EvalCause = components["schemas"]["EvalCause"];
type EvalCauseCounts = components["schemas"]["EvalCauseCounts"];
type EvalTotals = components["schemas"]["EvalTotals"];
type EvalModelUsage = components["schemas"]["EvalModelUsage"];
type ServedModel = components["schemas"]["ServedModel"];
type Cost = { costMicros: number | null; currency: string | null };

/** 까닭의 나눔마다의 이름과 표시 색이다. 어느 쪽인지는 서버가 정하고 여기서는 이름만 붙인다. */
export const EVAL_CAUSES: Record<
  EvalCause,
  { label: string; variant: "destructive" | "warning" | "info" | "outline" }
> = {
  ANSWER: { label: "비서의 답", variant: "destructive" },
  ENVIRONMENT: { label: "평가 환경", variant: "warning" },
  TIMED_OUT: { label: "시간 초과", variant: "info" },
  UNKNOWN: { label: "확인 필요", variant: "outline" },
};

/** 나눔마다의 수를 0 이 아닌 것만 정한 차례로 늘어놓는다. */
export function causeCounts(
  counts: EvalCauseCounts,
): { cause: EvalCause; count: number }[] {
  return [
    { cause: "ANSWER" as const, count: counts.answer },
    { cause: "ENVIRONMENT" as const, count: counts.environment },
    { cause: "TIMED_OUT" as const, count: counts.timedOut },
    { cause: "UNKNOWN" as const, count: counts.unknown },
  ].filter(({ count }) => count > 0);
}

/** 까닭 코드와 어긴 규칙의 글이다. 규칙에 미달했는데 이름이 남지 않은 결과도 그 사실을 적는다. */
export function causeText(
  reasonCode: string | null,
  rule: string | null,
): string {
  if (reasonCode === null) return "까닭 기록 없음";
  if (rule !== null) return `${evalReasonLabel(reasonCode)} · ${rule}`;
  return reasonCode === "RULES"
    ? `${evalReasonLabel(reasonCode)} · 규칙 이름 기록 없음`
    : evalReasonLabel(reasonCode);
}

/** 여러 문항의 시간을 더하면 몇 시간이 되므로 한 시간부터는 시간과 분으로 적는다. */
export function evalDuration(milliseconds: number | null): string {
  if (milliseconds === null) return "모름";
  const minutes = Math.floor(milliseconds / 60_000);
  return minutes < 60
    ? formatElapsed(milliseconds)
    : `${Math.floor(minutes / 60)}시간 ${minutes % 60}분`;
}

/** 확정되지 않은 비용은 0 이 아니라 「모름」 이다. */
export function evalCost({ costMicros, currency }: Cost): string {
  return costMicros === null ? "모름" : formatAmount(costMicros, currency);
}

/** 합계에서 빠진, 비용을 모르는 문항 수다. 모두 알면 비운다. */
export function costUnknownText(
  cost: Cost & { costUnknown: number },
): string | null {
  if (cost.costUnknown === 0) return null;
  return cost.costMicros === null
    ? `${cost.costUnknown}번의 비용을 몰라요`
    : `비용을 모르는 ${cost.costUnknown}번은 빠졌어요`;
}

/** 통과율이다. 평가 환경 때문에 재지 못한 문항도 분모에 넣는다(스펙 DECISION10). */
export function passRate(passed: number, ran: number): number {
  return ran === 0 ? 0 : Math.round((passed / ran) * 100);
}

/** 견준 값의 차이다. `base` 는 무엇과 견줬는지다. */
export function difference(
  value: number,
  format: (size: number) => string,
  base: "앞 기간" | "지난번" = "앞 기간",
): string {
  if (value === 0) return `${base}과 같아요`;
  return `${base}보다 ${value > 0 ? "+" : "-"}${format(Math.abs(value))}`;
}

export type TotalsChange = {
  passRate: string;
  elapsed: string;
  tokens: string;
  cost: string;
};

/**
 * 바로 앞 같은 길이의 기간과의 차이다. 앞 기간에 돈 문항이 없으면 모두 「비교할 기록 없음」 이다.
 *
 * <p>비용을 모르는 문항이 한 기간에라도 있으면 비용은 비교하지 않는다. 일부만 더한 값끼리 빼면 늘고 준 것으로 잘못 읽힌다.
 */
export function totalsChange(
  current: EvalTotals,
  previous: EvalTotals | null,
): TotalsChange {
  if (previous === null) {
    const none = "비교할 기록 없음";
    return { passRate: none, elapsed: none, tokens: none, cost: none };
  }
  return {
    passRate: difference(
      passRate(current.passed, current.items) -
        passRate(previous.passed, previous.items),
      (size) => `${size}%p`,
    ),
    elapsed: difference(current.elapsedMs - previous.elapsedMs, evalDuration),
    tokens: difference(
      current.inputTokens +
        current.outputTokens -
        previous.inputTokens -
        previous.outputTokens,
      (size) => size.toLocaleString("ko-KR"),
    ),
    cost:
      current.costUnknown > 0 ||
      previous.costUnknown > 0 ||
      current.costMicros === null ||
      previous.costMicros === null ||
      current.currency !== previous.currency
        ? "앞 기간과 비교할 수 없어요"
        : difference(current.costMicros - previous.costMicros, (size) =>
            formatAmount(size, current.currency),
          ),
  };
}

/** 모델 하나의 이름이다. 제공사, 모델, 강도 가운데 남은 것만 잇는다. */
export function modelName(model: ServedModel): string {
  return [
    providerLabel(model.provider),
    model.model ?? "모델 모름",
    model.reasoningEffort,
  ]
    .filter(Boolean)
    .join(" · ");
}

/** 평가가 정한 모델이나 단계의 이름이다. */
export function plannedName(
  usage: Pick<EvalModelUsage, "model" | "tier">,
): string {
  if (usage.model !== null) return modelName(usage.model);
  return usage.tier === null
    ? "기본 단계"
    : `${recordedTierLabel(usage.tier)} 단계`;
}

/** 실제로 답한 모델이다. 남은 기록이 없으면 「기록 없음」 이다. */
export function servedNames(served: readonly ServedModel[]): string {
  return served.length === 0
    ? "기록 없음"
    : served.map((model) => modelName(model)).join(", ");
}
