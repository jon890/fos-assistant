import Link from "next/link";
import { ChevronRight } from "lucide-react";
import { Badge } from "@fos/shared/components/ui/badge.tsx";
import { formatWhen } from "@fos/shared/lib/format.ts";
import { evalDuration, plannedName } from "../../lib/eval-overview.ts";
import { EVAL_TRIGGERS, evalStatus } from "../../lib/eval-run.ts";
import { modelCallLabel, type QualityEval } from "../../lib/quality-api.ts";

/** 평가 한 번의 줄이다. 시각, 고른 묶음, 정한 모델, 결과, 걸린 시간을 보이고 누르면 그 평가의 화면을 연다. */
export function QualityEvalRow({
  evaluation,
  titles,
}: {
  evaluation: QualityEval;
  titles: Record<string, string>;
}) {
  const status = evalStatus(evaluation);
  const running = evaluation.status === "RUNNING";
  const finished = evaluation.items.filter((item) => item.status !== "RUNNING");
  return (
    <li
      data-testid="quality-eval"
      className="overflow-hidden rounded-md border border-border bg-card"
    >
      <Link
        href={`/admin/quality/runs/${evaluation.publicId}`}
        prefetch={false}
        className="flex items-center gap-3 p-3 text-sm hover:bg-accent"
      >
        <span className="flex min-w-0 flex-1 flex-wrap items-center gap-x-3 gap-y-1">
          <span className="tabular-nums">
            {formatWhen(evaluation.startedAt)}
          </span>
          <span className="text-foreground-soft">
            {EVAL_TRIGGERS[evaluation.trigger]}
          </span>
          <span className="min-w-0 wrap-anywhere">
            {evaluation.bundles
              .map((bundle) => titles[bundle.id] ?? bundle.id)
              .join(", ")}
          </span>
          <span className="min-w-0 wrap-anywhere text-foreground-soft">
            {plannedName(evaluation)}
          </span>
          <Badge variant={status.variant}>{status.label}</Badge>
          {evaluation.source === "LOCAL" ? (
            <Badge variant="outline">로컬</Badge>
          ) : null}
          <span className="text-foreground-soft">
            {modelCallLabel(evaluation)}
          </span>
          <span className="text-foreground-soft tabular-nums">
            {running
              ? `문항 ${evaluation.itemCount}개 가운데 ${finished.length}개 끝냄`
              : `걸린 시간 ${evalDuration(evaluation.elapsedMs)}`}
          </span>
        </span>
        <ChevronRight
          aria-hidden="true"
          className="size-4 shrink-0 text-muted-foreground"
        />
      </Link>
    </li>
  );
}
