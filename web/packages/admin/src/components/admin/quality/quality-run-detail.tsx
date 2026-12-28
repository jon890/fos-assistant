"use client";

import { useCallback } from "react";
import Link from "next/link";
import { ChevronRight } from "lucide-react";
import { Badge } from "@fos/shared/components/ui/badge.tsx";
import { EmptyState } from "@fos/shared/components/ui/empty-state.tsx";
import { PageFrame } from "@fos/shared/components/ui/page-frame.tsx";
import {
  ListSkeleton,
  LoadFailure,
} from "@fos/shared/components/ui/page-state.tsx";
import { formatWhen } from "@fos/shared/lib/format.ts";
import {
  EvalItemResult,
  EvalModelTotals,
  EvalTurns,
  LocalNote,
  type ComparisonState,
} from "./eval-item-detail.tsx";
import { FactList } from "./fact-list.tsx";
import { StaleNote } from "./running-eval.tsx";
import { useEvalRead, type EvalRead } from "./use-eval-read.ts";
import {
  evalDuration,
  plannedName,
  servedNames,
} from "../../../lib/eval-overview.ts";
import {
  EVAL_BUNDLE_STATUS,
  EVAL_TRIGGERS,
  evalStatus,
  runningTurnText,
} from "../../../lib/eval-run.ts";
import {
  evalQuestionHref,
  fetchEvalBundles,
  fetchEvalComparison,
  fetchQualityEval,
  modelCallLabel,
  type EvalBundle,
  type EvalBundleResult,
  type EvalComparison,
  type EvalItem,
  type QualityEval,
} from "../../../lib/quality-api.ts";

export const isRunningEval = (run: QualityEval) => run.status === "RUNNING";

/** 비교 읽기의 상태를 문항이 받는 모양으로 바꾼다. */
export function comparisonState(
  read: EvalRead<EvalComparison>,
): ComparisonState {
  if (read.kind === "loading") return "loading";
  return read.kind === "ready" ? read.value.items : "failed";
}

/** 묶음 하나의 결과 줄이다. 답변 품질 기준에 미달한 까닭 코드를 함께 보인다. */
function BundleHead({
  result,
  title,
  headingId,
}: {
  result: EvalBundleResult;
  title: string;
  headingId: string;
}) {
  const status =
    result.status === null ? null : EVAL_BUNDLE_STATUS[result.status];
  const reasons = result.answer?.reasons ?? [];
  return (
    <div data-testid="quality-eval-bundle" className="space-y-1">
      <div className="flex flex-wrap items-center gap-x-2 gap-y-1">
        <h2 id={headingId} className="min-w-0 text-base font-semibold">
          {title}
        </h2>
        <Badge variant={status?.variant ?? "info"}>
          {status?.label ?? "도는 중"}
        </Badge>
      </div>
      {status ? (
        <p className="text-sm text-muted-foreground tabular-nums">
          {`문항 ${result.ran}개 가운데 ${result.passed}개 통과`}
          {result.skipped > 0 ? ` · 건너뜀 ${result.skipped}개` : ""}
          {result.errors > 0 ? ` · 오류 ${result.errors}개` : ""}
        </p>
      ) : null}
      {reasons.length > 0 ? (
        <p className="text-sm text-muted-foreground">
          {`기준 미달: ${reasons.join(", ")}`}
        </p>
      ) : null}
    </div>
  );
}

function ItemCard({
  item,
  run,
  comparison,
}: {
  item: EvalItem;
  run: QualityEval;
  comparison: ComparisonState;
}) {
  return (
    <li
      data-testid="quality-eval-item"
      className="rounded-md border border-border bg-card p-3 text-sm"
    >
      <EvalItemResult
        item={item}
        source={run.source}
        comparison={comparison}
        title={
          <h3 className="min-w-0 font-medium wrap-anywhere">
            <Link
              href={evalQuestionHref(
                item.bundle,
                item.question,
                run.publicId,
                item.attempt,
              )}
              prefetch={false}
              className="touch-area underline underline-offset-4"
            >
              {item.question}
            </Link>
          </h3>
        }
      >
        <details className="group">
          <summary className="flex min-h-11 cursor-pointer list-none items-center gap-1">
            <ChevronRight
              aria-hidden="true"
              className="size-4 shrink-0 text-muted-foreground transition-transform group-open:rotate-90"
            />
            차례와 모델별 비용
          </summary>
          <div className="space-y-3 border-t border-border pt-2">
            <EvalTurns item={item} />
            <EvalModelTotals items={[item]} />
          </div>
        </details>
      </EvalItemResult>
    </li>
  );
}

/** 도는 평가의 지금 자리다. */
function RunningNow({ run, readAt }: { run: QualityEval; readAt: number }) {
  const now = run.items.find((item) => item.status === "RUNNING");
  const finished = run.items.filter((item) => item.status !== "RUNNING");
  return (
    <section aria-label="지금 자리">
      <FactList
        facts={[
          {
            label: "지금 문항",
            value: now?.question ?? "다음 문항을 준비하고 있어요",
          },
          { label: "지금 차례", value: now ? runningTurnText(now) : "-" },
          {
            label: "끝낸 문항",
            value: `${run.itemCount}개 가운데 ${finished.length}개`,
          },
          {
            label: "지난 시간",
            value: evalDuration(
              Math.max(0, readAt - Date.parse(run.startedAt)),
            ),
          },
        ]}
      />
    </section>
  );
}

function RunSummary({ run, readAt }: { run: QualityEval; readAt: number }) {
  const status = evalStatus(run);
  const served = [
    ...new Map(
      run.items
        .flatMap((item) => item.usage?.served ?? [])
        .map((model) => [JSON.stringify(model), model]),
    ).values(),
  ];
  return (
    <div
      data-testid="eval-run-summary"
      className="space-y-3 rounded-md border border-border bg-card p-3 text-sm"
    >
      {run.source === "LOCAL" ? <LocalNote /> : null}
      <p className="flex flex-wrap items-center gap-x-3 gap-y-1">
        <Badge variant={status.variant}>{status.label}</Badge>
        <span className="tabular-nums">{formatWhen(run.startedAt)}</span>
        <span className="text-muted-foreground">
          {EVAL_TRIGGERS[run.trigger]}
        </span>
        <span className="text-muted-foreground">{modelCallLabel(run)}</span>
        {isRunningEval(run) ? null : (
          <span className="text-muted-foreground tabular-nums">
            {`걸린 시간 ${evalDuration(run.elapsedMs)}`}
          </span>
        )}
      </p>
      <div className="space-y-1">
        <p className="wrap-anywhere">{`정한 모델: ${plannedName(run)}`}</p>
        <p className="wrap-anywhere text-muted-foreground">
          {`답한 모델: ${servedNames(served)}`}
        </p>
      </div>
      {isRunningEval(run) ? <RunningNow run={run} readAt={readAt} /> : null}
      {!isRunningEval(run) && !run.cleaned ? (
        <p className="text-muted-foreground">
          문항이 만든 것을 아직 다 지우지 못했어요. 다음 평가나 하루 정리가 다시
          지워요.
        </p>
      ) : null}
    </div>
  );
}

/** 이 평가가 모델마다 쓴 양이다. 나눈 기록이 없는 문항은 0 으로 더하지 않고 그 수를 적는다. */
function RunModels({ items }: { items: readonly EvalItem[] }) {
  const ran = items.filter(
    (item) => item.status !== "SKIPPED" && item.status !== "RUNNING",
  );
  const missing = ran.filter((item) => item.usageByModel.length === 0).length;
  if (ran.length === 0) return null;
  return (
    <section
      aria-labelledby="eval-run-models"
      className="space-y-2 rounded-md border border-border bg-card p-3 text-sm"
    >
      <h2 id="eval-run-models" className="text-base font-semibold">
        모델마다 쓴 양
      </h2>
      <EvalModelTotals items={ran} />
      {missing > 0 && missing < ran.length ? (
        <p className="text-muted-foreground">
          {`모델마다 나눈 기록이 없는 문항 ${missing}개는 빠졌어요.`}
        </p>
      ) : null}
    </section>
  );
}

function RunBody({
  run,
  readAt,
  stale,
}: {
  run: QualityEval;
  readAt: number;
  stale: boolean;
}) {
  const readComparison = useCallback(
    () => fetchEvalComparison(run.publicId),
    [run.publicId],
  );
  // 도는 동안 문항이 늘면 그 문항의 앞 결과도 읽는다.
  const [comparisonRead, retryComparison] = useEvalRead<EvalComparison>(
    readComparison,
    undefined,
    run.items.length,
  );
  const [bundlesRead] = useEvalRead<EvalBundle[]>(fetchEvalBundles);
  const comparison = comparisonState(comparisonRead);
  const titles = bundlesRead.kind === "ready" ? bundlesRead.value : [];
  return (
    <div className="space-y-6">
      <RunSummary run={run} readAt={readAt} />
      {stale ? <StaleNote /> : null}
      <RunModels items={run.items} />
      {comparison === "failed" ? (
        <LoadFailure
          message="지난번 결과를 읽지 못해 차이를 보일 수 없어요"
          onRetry={retryComparison}
        />
      ) : null}
      {run.bundles.map((bundle) => {
        const items = run.items.filter((item) => item.bundle === bundle.id);
        const headingId = `eval-bundle-${bundle.id}`;
        return (
          <section
            key={bundle.id}
            aria-labelledby={headingId}
            className="space-y-3"
          >
            <BundleHead
              result={bundle}
              title={
                titles.find(({ id }) => id === bundle.id)?.title ?? bundle.id
              }
              headingId={headingId}
            />
            {items.length === 0 ? (
              <p className="text-sm text-muted-foreground">
                아직 시작한 문항이 없어요.
              </p>
            ) : (
              <ul className="space-y-2">
                {items.map((item) => (
                  <ItemCard
                    key={`${item.question}/${item.attempt}`}
                    item={item}
                    run={run}
                    comparison={comparison}
                  />
                ))}
              </ul>
            )}
          </section>
        );
      })}
    </div>
  );
}

/**
 * 평가 하나다. 문항마다 멈춘 차례와 까닭, 지난번과의 차이, 모델마다 쓴 양을 보인다. 도는 동안 5초마다 다시 읽는다
 * (docs/features/admin/admin-eval-service/spec.md 의 REQ3~REQ6).
 */
export function QualityRunDetail({ publicId }: { publicId: string }) {
  const readRun = useCallback(() => fetchQualityEval(publicId), [publicId]);
  const [read, retry] = useEvalRead<QualityEval>(readRun, isRunningEval);
  return (
    <PageFrame
      title="평가 실행"
      description="문항마다 멈춘 자리와 까닭, 같은 모델로 돌린 지난번과의 차이예요."
      back={{ href: "/admin/quality/runs", label: "실행 기록" }}
    >
      {read.kind === "loading" ? (
        <ListSkeleton />
      ) : read.kind === "failed" ? (
        <LoadFailure message="평가를 불러오지 못했어요" onRetry={retry} />
      ) : read.kind === "missing" ? (
        <EmptyState
          title="평가가 없어요"
          description="주소가 잘못됐거나 지워진 평가예요."
        />
      ) : (
        <RunBody run={read.value} readAt={read.readAt} stale={read.stale} />
      )}
    </PageFrame>
  );
}
