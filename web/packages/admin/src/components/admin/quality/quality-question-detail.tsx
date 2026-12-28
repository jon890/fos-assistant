"use client";

import { useCallback } from "react";
import Link from "next/link";
import { cn } from "cn";
import { Badge } from "@fos/shared/components/ui/badge.tsx";
import { EmptyState } from "@fos/shared/components/ui/empty-state.tsx";
import { PageFrame } from "@fos/shared/components/ui/page-frame.tsx";
import {
  ListSkeleton,
  LoadFailure,
} from "@fos/shared/components/ui/page-state.tsx";
import { formatTokens, formatWhen } from "@fos/shared/lib/format.ts";
import {
  EvalItemResult,
  EvalModelTotals,
  EvalTurns,
  LocalNote,
} from "./eval-item-detail.tsx";
import { comparisonState, isRunningEval } from "./quality-run-detail.tsx";
import { StaleNote } from "./running-eval.tsx";
import { useEvalRead } from "./use-eval-read.ts";
import {
  EVAL_CAUSES,
  causeText,
  evalCost,
  plannedName,
  servedNames,
} from "../../../lib/eval-overview.ts";
import {
  EVAL_ITEM_VARIANTS,
  itemElapsed,
  versionUnknown,
} from "../../../lib/eval-run.ts";
import {
  EVAL_ITEM_STATUS_LABELS,
  evalQuestionHref,
  fetchEvalComparison,
  fetchEvalQuestion,
  fetchQualityEval,
  type EvalComparison,
  type EvalQuestionDetail,
  type QualityEval,
} from "../../../lib/quality-api.ts";

const CARD = "rounded-md border border-border bg-card p-3 text-sm";

/** 고른 평가에서 이 문항이 낸 결과다. 차례와 모델마다의 비용은 평가 하나의 응답에만 있어 그 평가를 읽는다. */
function ChosenResult({
  bundleId,
  questionId,
  runPublicId,
  attempt,
}: {
  bundleId: string;
  questionId: string;
  runPublicId: string;
  attempt: number;
}) {
  const readRun = useCallback(
    () => fetchQualityEval(runPublicId),
    [runPublicId],
  );
  const readComparison = useCallback(
    () => fetchEvalComparison(runPublicId),
    [runPublicId],
  );
  const [read, retry] = useEvalRead<QualityEval>(readRun, isRunningEval);
  const [comparisonRead] = useEvalRead<EvalComparison>(readComparison);

  if (read.kind === "loading") return <ListSkeleton rows={2} />;
  if (read.kind === "failed")
    return (
      <LoadFailure
        message="이 결과의 차례를 불러오지 못했어요"
        onRetry={retry}
      />
    );
  const run = read.kind === "ready" ? read.value : null;
  const item = run?.items.find(
    (candidate) =>
      candidate.bundle === bundleId &&
      candidate.question === questionId &&
      candidate.attempt === attempt,
  );
  if (run === null || item === undefined)
    return (
      <EmptyState
        title="이 평가에는 이 문항의 결과가 없어요"
        description="아래 최근 결과에서 다른 평가를 골라 주세요."
      />
    );
  return (
    <div data-testid="eval-chosen-result" className={cn(CARD, "space-y-3")}>
      {run.source === "LOCAL" ? <LocalNote /> : null}
      <EvalItemResult
        item={item}
        source={run.source}
        comparison={comparisonState(comparisonRead)}
        title={
          <Link
            href={`/admin/quality/runs/${run.publicId}`}
            prefetch={false}
            className="touch-area underline underline-offset-4"
          >
            {`${formatWhen(item.startedAt ?? run.startedAt)} 평가`}
          </Link>
        }
      >
        <p className="wrap-anywhere">{`정한 모델: ${plannedName(run)}`}</p>
        <div>
          <h3 className="font-medium">차례</h3>
          <EvalTurns item={item} />
        </div>
        <div>
          <h3 className="font-medium">모델마다 쓴 양</h3>
          <EvalModelTotals items={[item]} />
        </div>
      </EvalItemResult>
      {read.kind === "ready" && read.stale ? <StaleNote /> : null}
    </div>
  );
}

/** 문항에 적은 차례와 기대다. */
function QuestionText({ text }: { text: EvalQuestionDetail["text"] }) {
  if (text === null)
    return (
      <EmptyState
        title="문항의 글이 없어요"
        description="지금 묶음에서 빠진 옛 문항이라 결과만 남아 있어요."
      />
    );
  return (
    <div className={cn(CARD, "space-y-4")}>
      <p className="text-muted-foreground">
        {`분류 ${text.tag} · 시간 상한 ${text.timeoutMinutes}분`}
      </p>
      <div>
        <h3 className="font-medium">보내는 차례</h3>
        <ol className="divide-y divide-border">
          {text.turns.map((turn, index) => {
            const notes = [
              turn.newConversation ? "새 대화로 보냄" : null,
              turn.attachment === null ? null : `첨부 ${turn.attachment}`,
              turn.card === null ? null : `승인 카드 ${turn.card}`,
              turn.actions.length === 0
                ? null
                : `화면 단추 ${turn.actions.join(", ")}`,
            ].filter(Boolean);
            return (
              <li
                key={index}
                data-testid="eval-question-turn"
                className="space-y-1 py-2"
              >
                <p className="text-muted-foreground">
                  {[`${index + 1}번째`, ...notes].join(" · ")}
                </p>
                <p className="wrap-anywhere whitespace-pre-wrap">
                  {turn.text === "" ? "보내는 글이 없는 차례예요." : turn.text}
                </p>
              </li>
            );
          })}
        </ol>
      </div>
      <div>
        <h3 className="font-medium">기대</h3>
        {text.expect.length === 0 ? (
          <p className="text-muted-foreground">적어 둔 기대가 없어요.</p>
        ) : (
          <dl className="divide-y divide-border">
            {text.expect.map(({ key, value }) => (
              <div key={key} data-testid="eval-expect" className="py-2">
                <dt className="wrap-anywhere text-muted-foreground">{key}</dt>
                <dd className="wrap-anywhere whitespace-pre-wrap">{value}</dd>
              </div>
            ))}
          </dl>
        )}
      </div>
    </div>
  );
}

/** 최근 결과의 한 줄이다. 누르면 그 평가의 결과를 위에 펼친다. */
function ResultRow({
  detail,
  result,
  chosen,
}: {
  detail: EvalQuestionDetail;
  result: EvalQuestionDetail["results"][number];
  chosen: boolean;
}) {
  const blocked = result.status === "FAILED" || result.status === "TIMED_OUT";
  return (
    <li data-testid="eval-question-result">
      <Link
        href={evalQuestionHref(
          detail.bundle,
          detail.question,
          result.runPublicId,
          result.attempt,
        )}
        prefetch={false}
        aria-current={chosen ? "true" : undefined}
        className={cn("block space-y-1 p-3 hover:bg-accent", {
          "bg-accent": chosen,
        })}
      >
        <span className="flex flex-wrap items-center gap-x-2 gap-y-1">
          <span className="font-medium tabular-nums">
            {formatWhen(result.startedAt)}
          </span>
          <Badge variant={EVAL_ITEM_VARIANTS[result.status]}>
            {EVAL_ITEM_STATUS_LABELS[result.status]}
          </Badge>
          {result.cause && result.cause !== "TIMED_OUT" ? (
            <Badge variant={EVAL_CAUSES[result.cause].variant}>
              {EVAL_CAUSES[result.cause].label}
            </Badge>
          ) : null}
          {result.source === "LOCAL" ? (
            <Badge variant="outline">로컬</Badge>
          ) : null}
          {versionUnknown(result.source, result) ? (
            <Badge variant="outline">버전 모름</Badge>
          ) : null}
          {result.mismatched ? (
            <Badge variant="warning">다른 모델이 답함</Badge>
          ) : null}
        </span>
        {blocked ? (
          <span className="block wrap-anywhere">
            {[
              result.stoppedTurn === null
                ? "멈춘 차례 기록 없음"
                : `${result.stoppedTurn}번째 차례에서 멈춤`,
              causeText(result.reasonCode, result.rule),
            ].join(" · ")}
          </span>
        ) : null}
        <span className="block wrap-anywhere text-foreground-soft">
          {`정한 모델 ${plannedName(result)} · 답한 모델 ${servedNames(result.served)}`}
        </span>
        {result.status === "SKIPPED" ? null : (
          <span className="block text-foreground-soft tabular-nums">
            {[
              `시간 ${itemElapsed(result.elapsedMs)}`,
              `토큰 ${
                result.inputTokens === null || result.outputTokens === null
                  ? "모름"
                  : formatTokens(result.inputTokens + result.outputTokens)
              }`,
              `비용 ${evalCost(result)}`,
            ].join(" · ")}
          </span>
        )}
      </Link>
    </li>
  );
}

function QuestionBody({
  detail,
  runPublicId,
  attempt,
}: {
  detail: EvalQuestionDetail;
  runPublicId: string | null;
  attempt: number;
}) {
  // 로컬의 통과가 운영에서 막힌 것을 가리지 않게, 고른 결과가 없으면 운영의 마지막 결과를 먼저 연다
  const chosen =
    runPublicId === null
      ? (detail.results.find(({ source }) => source === "OPERATIONS") ??
        detail.results[0] ??
        null)
      : { runPublicId, attempt };
  return (
    <div className="space-y-6">
      <section aria-labelledby="eval-question-chosen" className="space-y-3">
        <h2 id="eval-question-chosen" className="text-base font-semibold">
          {runPublicId === null ? "마지막 결과" : "고른 결과"}
        </h2>
        {chosen === null ? (
          <EmptyState
            title="아직 결과가 없어요"
            description="최근 90일 안에 이 문항을 돌린 평가가 없어요."
          />
        ) : (
          <ChosenResult
            key={`${chosen.runPublicId}/${chosen.attempt}`}
            bundleId={detail.bundle}
            questionId={detail.question}
            runPublicId={chosen.runPublicId}
            attempt={chosen.attempt}
          />
        )}
      </section>
      <section aria-labelledby="eval-question-text" className="space-y-3">
        <h2 id="eval-question-text" className="text-base font-semibold">
          문항
        </h2>
        <QuestionText text={detail.text} />
      </section>
      {detail.results.length > 0 ? (
        <section aria-labelledby="eval-question-results" className="space-y-3">
          <h2 id="eval-question-results" className="text-base font-semibold">
            최근 90일 결과
          </h2>
          <ul className="divide-y divide-border overflow-hidden rounded-md border border-border bg-card text-sm">
            {detail.results.map((result) => (
              <ResultRow
                key={`${result.runPublicId}/${result.attempt}`}
                detail={detail}
                result={result}
                chosen={
                  result.runPublicId === chosen?.runPublicId &&
                  result.attempt === chosen.attempt
                }
              />
            ))}
          </ul>
        </section>
      ) : null}
    </div>
  );
}

/**
 * 문항 하나다. 고른 결과의 차례와 까닭, 지난번과의 차이를 먼저, 이어서 문항의 글과 최근 결과를 보인다
 * (docs/features/admin/admin-eval-service/spec.md 의 REQ3~REQ5).
 */
export function QualityQuestionDetail({
  bundleId,
  questionId,
  runPublicId,
  attempt,
}: {
  bundleId: string;
  questionId: string;
  runPublicId: string | null;
  attempt: number;
}) {
  const readQuestion = useCallback(
    () => fetchEvalQuestion(bundleId, questionId),
    [bundleId, questionId],
  );
  const [read, retry] = useEvalRead<EvalQuestionDetail>(readQuestion);
  return (
    <PageFrame
      title={questionId}
      description={read.kind === "ready" ? read.value.bundleTitle : bundleId}
      back={{
        href: `/admin/quality/questions?bundle=${encodeURIComponent(bundleId)}`,
        label: "문항",
      }}
    >
      {read.kind === "loading" ? (
        <ListSkeleton />
      ) : read.kind === "failed" ? (
        <LoadFailure message="문항을 불러오지 못했어요" onRetry={retry} />
      ) : read.kind === "missing" ? (
        <EmptyState
          title="문항이 없어요"
          description="묶음에 없고 최근 90일 안의 결과도 없는 문항이에요."
        />
      ) : (
        <QuestionBody
          detail={read.value}
          runPublicId={runPublicId}
          attempt={attempt}
        />
      )}
    </PageFrame>
  );
}
