"use client";

import Link from "next/link";
import { useEffect, useState } from "react";
import { Badge } from "@fos/shared/components/ui/badge.tsx";
import { EmptyState } from "@fos/shared/components/ui/empty-state.tsx";
import { Label } from "@fos/shared/components/ui/label.tsx";
import { NativeSelect } from "@fos/shared/components/ui/native-select.tsx";
import { PageFrame } from "@fos/shared/components/ui/page-frame.tsx";
import {
  ListSkeleton,
  LoadFailure,
} from "@fos/shared/components/ui/page-state.tsx";
import { formatWhen } from "@fos/shared/lib/format.ts";
import { EVAL_CAUSES, causeText } from "../../../lib/eval-overview.ts";
import {
  EVAL_ITEM_STATUS_LABELS,
  evalQuestionHref,
  fetchEvalBundles,
  fetchEvalQuestions,
  type EvalBundle,
  type EvalQuestionRow,
} from "../../../lib/quality-api.ts";
import { readJson } from "../../../lib/read-json.ts";

/** 문항 하나와 마지막 결과의 줄이다. 누르면 문항 하나의 화면을 연다. */
function QuestionRow({
  bundleId,
  row,
}: {
  bundleId: string;
  row: EvalQuestionRow;
}) {
  const last = row.lastResult;
  return (
    <li
      data-testid="eval-question"
      className="flex flex-wrap items-baseline justify-between gap-x-4 gap-y-1 py-2"
    >
      <span className="min-w-0">
        <Link
          href={evalQuestionHref(bundleId, row.question)}
          prefetch={false}
          className="touch-area font-medium wrap-anywhere underline underline-offset-4"
        >
          {row.question}
        </Link>
        <span className="text-muted-foreground">{` · 차례 ${row.turnCount}개`}</span>
        {last?.cause ? (
          <span className="mt-1 flex flex-wrap items-baseline gap-x-2 gap-y-1 text-muted-foreground">
            <Badge variant={EVAL_CAUSES[last.cause].variant}>
              {EVAL_CAUSES[last.cause].label}
            </Badge>
            <span className="min-w-0 wrap-anywhere">
              {causeText(last.reasonCode, last.rule)}
            </span>
          </span>
        ) : null}
      </span>
      <span className="text-muted-foreground tabular-nums">
        {last === null
          ? "최근 90일 결과 없음"
          : `${EVAL_ITEM_STATUS_LABELS[last.status]} · ${formatWhen(last.startedAt)}`}
      </span>
    </li>
  );
}

/** 묶음 하나의 문항이다. 묶음을 바꾸면 부르는 쪽이 `key` 로 새로 그린다. */
function QuestionList({ bundleId }: { bundleId: string }) {
  const [rows, setRows] = useState<EvalQuestionRow[] | null>(null);
  const [failed, setFailed] = useState(false);
  const [attempt, setAttempt] = useState(0);

  useEffect(() => {
    let cancelled = false;
    void readJson<EvalQuestionRow[]>(fetchEvalQuestions(bundleId)).then(
      (next) => {
        if (cancelled) return;
        if (next === null) setFailed(true);
        else setRows(next);
      },
    );
    return () => {
      cancelled = true;
    };
  }, [bundleId, attempt]);

  if (failed)
    return (
      <LoadFailure
        message="문항을 불러오지 못했어요"
        onRetry={() => {
          setFailed(false);
          setAttempt((value) => value + 1);
        }}
      />
    );
  if (rows === null) return <ListSkeleton />;
  if (rows.length === 0)
    return (
      <EmptyState
        title="문항이 없어요"
        description="이 묶음에는 아직 문항이 없어요."
      />
    );
  return (
    <ul className="divide-y divide-border rounded-md border border-border bg-card px-3 text-sm">
      {rows.map((row) => (
        <QuestionRow key={row.question} bundleId={bundleId} row={row} />
      ))}
    </ul>
  );
}

/** 품질의 「문항」 탭이다. 묶음을 골라 문항과 마지막 결과를 본다. `initialBundle` 은 문항 화면에서 돌아올 때 고를 묶음이다. */
export function QualityQuestions({
  initialBundle,
}: {
  initialBundle: string | null;
}) {
  const [bundles, setBundles] = useState<EvalBundle[] | null>(null);
  const [failed, setFailed] = useState(false);
  const [attempt, setAttempt] = useState(0);
  const [chosen, setChosen] = useState<string | null>(null);

  useEffect(() => {
    let cancelled = false;
    void readJson<EvalBundle[]>(fetchEvalBundles()).then((next) => {
      if (cancelled) return;
      if (next === null) setFailed(true);
      else setBundles(next);
    });
    return () => {
      cancelled = true;
    };
  }, [attempt]);

  const initial = bundles?.find((bundle) => bundle.id === initialBundle);
  const bundleId = chosen ?? initial?.id ?? bundles?.[0]?.id ?? null;

  return (
    <PageFrame
      title="문항"
      description="평가 묶음에 든 문항과 최근 90일 안의 마지막 결과예요."
    >
      {failed ? (
        <LoadFailure
          message="평가 묶음을 불러오지 못했어요"
          onRetry={() => {
            setFailed(false);
            setAttempt((value) => value + 1);
          }}
        />
      ) : bundles === null ? (
        <ListSkeleton />
      ) : bundleId === null ? (
        <EmptyState
          title="평가 묶음이 없어요"
          description="평가 묶음이 생기면 문항이 여기에 보여요."
        />
      ) : (
        <div className="space-y-4">
          <div className="space-y-1">
            <Label htmlFor="eval-question-bundle">묶음</Label>
            <NativeSelect
              id="eval-question-bundle"
              className="max-w-md"
              value={bundleId}
              onChange={(event) => setChosen(event.target.value)}
            >
              {bundles.map((bundle) => (
                <option key={bundle.id} value={bundle.id}>
                  {`${bundle.title} · 문항 ${bundle.questionCount}개`}
                </option>
              ))}
            </NativeSelect>
          </div>
          <QuestionList key={bundleId} bundleId={bundleId} />
        </div>
      )}
    </PageFrame>
  );
}
