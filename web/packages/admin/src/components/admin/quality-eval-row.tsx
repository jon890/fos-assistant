"use client";

import Link from "next/link";
import { ChevronRight } from "lucide-react";
import { Badge } from "@fos/shared/components/ui/badge.tsx";
import { formatElapsed, formatWhen } from "@fos/shared/lib/format.ts";
import { recordedTierLabel } from "@fos/shared/lib/model-tiers.ts";
import {
  EVAL_REASON_LABELS,
  REASON_LABELS,
  modelCallLabel,
  type EvalBundleResult,
  type EvalItem,
  type QualityEval,
} from "../../lib/quality-api.ts";

type Variant = "success" | "destructive" | "info" | "warning";

const STATUS: Record<
  QualityEval["status"],
  { label: string; variant: Variant }
> = {
  PASSED: { label: "통과", variant: "success" },
  FAILED: { label: "실패", variant: "destructive" },
  RUNNING: { label: "평가 중", variant: "info" },
};

/** 통과하지 못한 문항이 모두 평가 비서의 Control Plane 연결이 없던 환경 오류인 평가다. */
const ENVIRONMENT_ERROR = { label: "환경 오류", variant: "warning" } as const;

const BUNDLE_STATUS: Record<
  NonNullable<EvalBundleResult["status"]>,
  { label: string; variant: Variant }
> = {
  PASSED: { label: "통과", variant: "success" },
  FAILED: { label: "미달", variant: "destructive" },
  PENDING_COMPARE: { label: "사람 비교 대기", variant: "info" },
  EXTERNAL: { label: "밖에서 채점", variant: "info" },
};

const ITEM_STATUS: Record<EvalItem["status"], string> = {
  RUNNING: "도는 중",
  PASSED: "통과",
  FAILED: "실패",
  TIMED_OUT: "시간 초과",
  SKIPPED: "건너뜀",
};

const TRIGGER: Record<QualityEval["trigger"], string> = {
  ADMIN: "지금 돌리기",
  PIPELINE: "배포",
};

function reasonLabel(code: string): string {
  return EVAL_REASON_LABELS[code] ?? REASON_LABELS[code] ?? code;
}

/** 묶음 하나의 결과 줄이다. 답변 품질 기준에 미달한 까닭 코드를 함께 보인다. */
function BundleLine({
  result,
  title,
}: {
  result: EvalBundleResult;
  title: string;
}) {
  const status = result.status === null ? null : BUNDLE_STATUS[result.status];
  const reasons = result.answer?.reasons ?? [];
  return (
    <li
      data-testid="quality-eval-bundle"
      className="flex flex-wrap items-baseline justify-between gap-x-3 gap-y-1 py-1"
    >
      <span className="min-w-0">
        <span className="font-medium">{title}</span>
        {status ? (
          <Badge variant={status.variant} className="ml-2">
            {status.label}
          </Badge>
        ) : (
          <span className="text-muted-foreground"> · 도는 중</span>
        )}
        {reasons.length > 0 ? (
          <span className="block text-muted-foreground">{`기준 미달: ${reasons.join(", ")}`}</span>
        ) : null}
      </span>
      <span className="tabular-nums text-muted-foreground">
        {`통과 ${result.passed}/${result.ran}`}
        {result.skipped > 0 ? ` · 건너뜀 ${result.skipped}` : ""}
        {result.errors > 0 ? ` · 오류 ${result.errors}` : ""}
      </span>
    </li>
  );
}

/** 문항 하나의 결과 줄이다. 남겨 둔 대화(실패와 사람 비교 문항)는 대화 보기와 실행 트리로 잇는다. */
function ItemLine({ item }: { item: EvalItem }) {
  const passed = item.status === "PASSED";
  const reason = [
    item.reasonCode ? reasonLabel(item.reasonCode) : null,
    ...item.failures,
  ]
    .filter(Boolean)
    .join(", ");
  return (
    <li
      data-testid="quality-eval-item"
      className="flex flex-wrap items-baseline justify-between gap-x-3 gap-y-1 py-1"
    >
      <span className="min-w-0">
        <span className="font-medium break-all">{item.question}</span>
        <span
          className={
            passed
              ? "text-success"
              : item.status === "SKIPPED" || item.status === "RUNNING"
                ? "text-muted-foreground"
                : "text-destructive"
          }
        >
          {` · ${ITEM_STATUS[item.status]}`}
        </span>
        {item.keep ? (
          <span className="text-muted-foreground"> · 사람 비교</span>
        ) : null}
        {reason ? (
          <span className="block break-all text-muted-foreground">
            {reason}
          </span>
        ) : null}
      </span>
      <span className="flex flex-wrap items-baseline gap-2 text-muted-foreground">
        {item.conversationPublicId ? (
          <Link
            href={`/admin/quality/conversations/${item.conversationPublicId}`}
            prefetch={false}
            className="underline underline-offset-4"
          >
            대화 보기
          </Link>
        ) : null}
        {item.executionIds.map((id) => (
          <Link
            key={id}
            href={`/admin/quality/executions/${id}`}
            prefetch={false}
            className="underline underline-offset-4"
          >
            {`실행 #${id}`}
          </Link>
        ))}
        <span className="tabular-nums">{formatElapsed(item.elapsedMs)}</span>
      </span>
    </li>
  );
}

/**
 * 평가 한 번의 줄이다. 시각, 고른 묶음, 모델 단계, 결과, 걸린 시간을 한 줄로 보이고 펼치면 묶음 결과와 문항 결과를 보인다.
 *
 * <p>문항은 묶음마다 모아 묶음 결과 아래에 둔다. 실패한 평가는 처음부터 펼친다.
 */
export function QualityEvalRow({
  evaluation,
  titles,
}: {
  evaluation: QualityEval;
  titles: Record<string, string>;
}) {
  const status =
    evaluation.status === "FAILED" && evaluation.environmentError
      ? ENVIRONMENT_ERROR
      : STATUS[evaluation.status];
  const titleOf = (id: string) => titles[id] ?? id;
  return (
    <li
      id={`eval-${evaluation.publicId}`}
      data-testid="quality-eval"
      className="scroll-mt-4 rounded-md border border-border bg-card"
    >
      <details
        className="group"
        open={evaluation.status === "FAILED" ? true : undefined}
      >
        <summary className="flex cursor-pointer list-none flex-wrap items-center gap-x-3 gap-y-1 p-3 text-sm">
          <ChevronRight
            aria-hidden="true"
            className="size-4 shrink-0 text-muted-foreground transition-transform group-open:rotate-90"
          />
          <span className="tabular-nums">
            {formatWhen(evaluation.startedAt)}
          </span>
          <span className="text-muted-foreground">
            {TRIGGER[evaluation.trigger] ?? evaluation.trigger}
          </span>
          <span className="min-w-0">
            {evaluation.bundles.map((bundle) => titleOf(bundle.id)).join(", ")}
          </span>
          <span className="text-muted-foreground">
            {evaluation.tier ? recordedTierLabel(evaluation.tier) : "기본 단계"}
          </span>
          <Badge variant={status.variant}>{status.label}</Badge>
          <span className="text-muted-foreground">
            {modelCallLabel(evaluation)}
          </span>
          <span className="ml-auto tabular-nums text-muted-foreground">
            {evaluation.elapsedMs === null
              ? `${evaluation.items.length}/${evaluation.itemCount}`
              : formatElapsed(evaluation.elapsedMs)}
          </span>
        </summary>
        <div className="space-y-3 border-t border-border px-3 pb-3 text-sm">
          {evaluation.bundles.map((bundle) => {
            const items = evaluation.items.filter(
              (item) => item.bundle === bundle.id,
            );
            return (
              <section key={bundle.id} aria-label={titleOf(bundle.id)}>
                <ul>
                  <BundleLine result={bundle} title={titleOf(bundle.id)} />
                </ul>
                {items.length === 0 ? (
                  <p className="py-1 pl-3 text-muted-foreground">
                    아직 끝난 문항이 없어요.
                  </p>
                ) : (
                  <ul className="divide-y divide-border pl-3">
                    {items.map((item) => (
                      <ItemLine
                        key={`${item.bundle}/${item.question}`}
                        item={item}
                      />
                    ))}
                  </ul>
                )}
              </section>
            );
          })}
          {evaluation.status !== "RUNNING" && !evaluation.cleaned ? (
            <p className="text-muted-foreground">
              문항이 만든 것을 아직 다 지우지 못했어요. 다음 평가나 하루 정리가
              다시 지워요.
            </p>
          ) : null}
        </div>
      </details>
    </li>
  );
}
