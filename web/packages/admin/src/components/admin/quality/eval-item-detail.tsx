import type { ReactNode } from "react";
import Link from "next/link";
import { Badge } from "@fos/shared/components/ui/badge.tsx";
import { formatTokens } from "@fos/shared/lib/format.ts";
import { FactList } from "./fact-list.tsx";
import {
  EVAL_CAUSES,
  costUnknownText,
  evalCost,
  modelName,
  servedNames,
} from "../../../lib/eval-overview.ts";
import {
  EVAL_ITEM_VARIANTS,
  EVAL_TURN_STATES,
  itemChange,
  itemElapsed,
  itemReason,
  modelTotals,
  runningTurnText,
  stopText,
  turnElapsed,
  turnStepLabel,
  versionUnknown,
  type ModelTotal,
} from "../../../lib/eval-run.ts";
import {
  EVAL_ITEM_STATUS_LABELS,
  type EvalComparison,
  type EvalItem,
  type QualityEval,
} from "../../../lib/quality-api.ts";

/** 비교를 읽는 중이면 `loading`, 읽지 못했으면 `failed`, 읽었으면 문항마다의 앞 결과다. */
export type ComparisonState = "loading" | "failed" | EvalComparison["items"];

/** 이 결과가 운영에서 돈 것이 아니라는 안내다. 운영 결과에는 아무것도 붙이지 않는다. */
export function LocalNote() {
  return (
    <p>
      <Badge variant="outline">로컬</Badge> 개발자가 로컬에서 돌려 올린
      결과예요. 운영에서 돈 결과가 아니에요.
    </p>
  );
}

/** 차례마다 한 일과 걸린 시간이다. 차례가 저장되지 않은 문항은 비어 있는 까닭을 보인다. */
export function EvalTurns({ item }: { item: EvalItem }) {
  if (item.turns.length === 0)
    return (
      <p className="text-muted-foreground">
        차례 기록이 없어요. 차례를 저장하기 전에 돌았거나 차례를 시작하지 못한
        문항이에요.
      </p>
    );
  return (
    <ol className="divide-y divide-border">
      {item.turns.map((turn) => (
        <li
          key={turn.index}
          data-testid="eval-turn"
          className="flex flex-wrap items-baseline justify-between gap-x-4 gap-y-1 py-2"
        >
          <span className="flex min-w-0 flex-wrap items-baseline gap-x-2 gap-y-1">
            <span className="font-medium">{`${turn.index}번째 차례`}</span>
            <Badge variant={EVAL_TURN_STATES[turn.state].variant}>
              {EVAL_TURN_STATES[turn.state].label}
            </Badge>
            <span className="text-muted-foreground">
              {`마지막으로 한 일: ${turnStepLabel(turn)}`}
            </span>
          </span>
          <span className="text-muted-foreground tabular-nums">
            {turnElapsed(turn)}
          </span>
        </li>
      ))}
    </ol>
  );
}

function ModelTotalRows({ rows }: { rows: readonly ModelTotal[] }) {
  return (
    <ul className="divide-y divide-border">
      {rows.map((row) => (
        <li
          key={JSON.stringify([row.provider, row.model])}
          data-testid={row.judge ? "eval-judge-model" : "eval-answer-model"}
          className="space-y-2 py-2"
        >
          <p className="font-medium wrap-anywhere">
            {modelName({ ...row, reasoningEffort: null })}
          </p>
          <FactList
            facts={[
              { label: "실행", value: `${row.executions}번` },
              { label: "입력 토큰", value: formatTokens(row.inputTokens) },
              { label: "출력 토큰", value: formatTokens(row.outputTokens) },
              {
                label: "비용",
                value: evalCost(row),
                note: costUnknownText(row),
              },
            ]}
          />
        </li>
      ))}
    </ul>
  );
}

/** 모델마다 쓴 양과 비용이다. 채점 모델은 문항 합계에 들지 않아 따로 묶는다. */
export function EvalModelTotals({ items }: { items: readonly EvalItem[] }) {
  const rows = modelTotals(items);
  const answered = rows.filter((row) => !row.judge);
  const judged = rows.filter((row) => row.judge);
  return (
    <div className="space-y-3">
      {answered.length === 0 ? (
        <p className="text-muted-foreground">
          모델마다 나눈 기록이 없어요. 이 값을 저장하기 전에 돌았거나 모델을
          부르지 않았어요.
        </p>
      ) : (
        <ModelTotalRows rows={answered} />
      )}
      {judged.length > 0 ? (
        <div>
          <p className="flex flex-wrap items-baseline gap-x-2 gap-y-1">
            <Badge variant="outline">채점 모델</Badge>
            <span className="text-muted-foreground">
              답을 채점하는 데 쓴 양이에요. 문항의 토큰과 비용에는 들어 있지
              않아요.
            </span>
          </p>
          <ModelTotalRows rows={judged} />
        </div>
      ) : null}
    </div>
  );
}

function comparisonNote(
  item: EvalItem,
  comparison: ComparisonState,
): { status: string; change: ReturnType<typeof itemChange> | null } {
  if (comparison === "loading")
    return { status: "지난번 결과를 읽고 있어요", change: null };
  if (comparison === "failed")
    return { status: "지난번 결과를 읽지 못했어요", change: null };
  const found = comparison.find(
    (candidate) =>
      candidate.bundle === item.bundle && candidate.question === item.question,
  );
  if (!found?.previous) return { status: "비교할 기록 없음", change: null };
  const change = itemChange(item, found.previous);
  return { status: change.status, change };
}

/** 문항 결과의 시간, 토큰, 비용, 답한 모델과 지난번과의 차이다. */
function ItemFacts({
  item,
  comparison,
}: {
  item: EvalItem;
  comparison: ComparisonState;
}) {
  const { status, change } = comparisonNote(item, comparison);
  const { inputTokens, outputTokens, costMicros, currency, served } =
    item.usage ?? {};
  return (
    <>
      <p className="text-muted-foreground">{status}</p>
      <FactList
        facts={[
          {
            label: "걸린 시간",
            value: itemElapsed(item.elapsedMs),
            note: change?.elapsed,
          },
          {
            label: "토큰",
            value:
              inputTokens === undefined || outputTokens === undefined
                ? "모름"
                : formatTokens(inputTokens + outputTokens),
            note: change?.tokens,
          },
          {
            label: "비용",
            value: evalCost({
              costMicros: costMicros ?? null,
              currency: currency ?? null,
            }),
            note: change?.cost,
          },
          { label: "답한 모델", value: servedNames(served ?? []) },
        ]}
      />
    </>
  );
}

/**
 * 문항 결과 하나다. 어느 차례에서 무엇을 하다 멈췄는지, 지난번과의 차이, 남긴 대화로 가는 길을 보인다.
 *
 * <p>실행 화면과 문항 화면이 함께 쓴다. `title` 은 부르는 화면이 정한 이름이고 `children` 은 그 아래에 붙는 차례와 모델이다.
 */
export function EvalItemResult({
  item,
  source,
  comparison,
  title,
  children,
}: {
  item: EvalItem;
  source: QualityEval["source"];
  comparison: ComparisonState;
  title: ReactNode;
  children: ReactNode;
}) {
  const reason = itemReason(item);
  const stopped = stopText(item);
  return (
    <div className="space-y-3">
      <div className="space-y-1">
        <div className="flex flex-wrap items-center gap-x-2 gap-y-1">
          {title}
          <Badge variant={EVAL_ITEM_VARIANTS[item.status]}>
            {EVAL_ITEM_STATUS_LABELS[item.status]}
          </Badge>
          {/* 시간 초과는 상태 배지가 이미 말한다. */}
          {item.cause && item.cause !== "TIMED_OUT" ? (
            <Badge variant={EVAL_CAUSES[item.cause].variant}>
              {EVAL_CAUSES[item.cause].label}
            </Badge>
          ) : null}
          {item.reasonCode === "MODEL_MISMATCH" ? (
            <Badge variant="warning">다른 모델이 답함</Badge>
          ) : null}
          {item.keep ? <Badge variant="outline">사람 비교</Badge> : null}
          {versionUnknown(source, item) ? (
            <Badge variant="outline">버전 모름</Badge>
          ) : null}
        </div>
        {stopped ? <p className="font-medium">{stopped}</p> : null}
        {reason ? (
          <p className="wrap-anywhere text-muted-foreground">{reason}</p>
        ) : null}
      </div>
      {item.status === "RUNNING" ? (
        <p>{runningTurnText(item)}</p>
      ) : item.status === "SKIPPED" ? null : (
        <ItemFacts item={item} comparison={comparison} />
      )}
      {item.status === "SKIPPED" ? null : children}
      {item.conversationPublicId || item.executionIds.length > 0 ? (
        <p className="flex flex-wrap gap-x-3 gap-y-1 text-muted-foreground">
          {item.conversationPublicId ? (
            <Link
              href={`/admin/quality/conversations/${item.conversationPublicId}`}
              prefetch={false}
              className="touch-area underline underline-offset-4"
            >
              대화 보기
            </Link>
          ) : null}
          {item.executionIds.map((id) => (
            <Link
              key={id}
              href={`/admin/quality/executions/${id}`}
              prefetch={false}
              className="touch-area underline underline-offset-4"
            >
              {`실행 #${id}`}
            </Link>
          ))}
        </p>
      ) : null}
    </div>
  );
}
