"use client";

import { useCallback, useEffect, useState } from "react";
import Link from "next/link";
import { Badge } from "@fos/shared/components/ui/badge.tsx";
import { LoadFailure } from "@fos/shared/components/ui/page-state.tsx";
import { FactList } from "./fact-list.tsx";
import { useEvalRead } from "./use-eval-read.ts";
import { evalDuration } from "../../../lib/eval-overview.ts";
import { evalStatus } from "../../../lib/eval-run.ts";
import {
  fetchEvalOverview,
  fetchQualityEval,
  type EvalOverview,
  type QualityEval,
} from "../../../lib/quality-api.ts";

type Running = NonNullable<EvalOverview["running"]>;

/** 도는 평가의 자리는 고른 기간과 상관없어 가장 짧은 기간으로 읽는다. 5초마다 긴 기간을 다시 세지 않게 한다. */
const readRunning = () => fetchEvalOverview(1);
const isRunning = (overview: EvalOverview) => overview.running !== null;

const LINK = "touch-area underline underline-offset-4";

/** 다시 읽기가 실패해 앞의 값을 보이는 중이라는 안내다. */
export function StaleNote() {
  return (
    <p role="status" className="text-sm text-muted-foreground">
      지금 자리를 다시 읽지 못했어요. 마지막으로 읽은 값이고 잠시 뒤 다시
      읽어요.
    </p>
  );
}

function RunningPlace({
  running,
  readAt,
  stale,
}: {
  running: Running;
  readAt: number;
  stale: boolean;
}) {
  const since = (startedAt: string) =>
    evalDuration(Math.max(0, readAt - Date.parse(startedAt)));
  return (
    <section
      aria-labelledby="eval-running"
      className="space-y-3 rounded-md border border-border bg-card p-3 text-sm"
    >
      <div className="flex flex-wrap items-center justify-between gap-x-3 gap-y-1">
        <h2 id="eval-running" className="text-base font-semibold">
          도는 중인 평가
        </h2>
        <Link
          href={`/admin/quality/runs/${running.publicId}`}
          prefetch={false}
          className={LINK}
        >
          도는 평가 보기
        </Link>
      </div>
      <FactList
        facts={[
          {
            label: "지금 문항",
            value: running.question ?? "다음 문항을 준비하고 있어요",
            note: running.bundleTitle,
          },
          {
            label: "지금 차례",
            value:
              running.question === null
                ? "-"
                : running.turn === null
                  ? "첫 차례를 시작하기 전"
                  : `${running.turn}번째`,
            note:
              running.questionStartedAt === null
                ? null
                : `이 문항에서 ${since(running.questionStartedAt)} 지남`,
          },
          {
            label: "끝낸 문항",
            value: `${running.itemCount}개 가운데 ${running.finishedItems}개`,
          },
          { label: "지난 시간", value: since(running.startedAt) },
        ]}
      />
      {stale ? <StaleNote /> : null}
    </section>
  );
}

/** 보고 있던 평가가 끝난 뒤의 결과 한 줄이다. */
function EndedEval({ publicId }: { publicId: string }) {
  const readRun = useCallback(() => fetchQualityEval(publicId), [publicId]);
  const [read] = useEvalRead<QualityEval>(readRun);
  const status = read.kind === "ready" ? evalStatus(read.value) : null;
  return (
    <p
      role="status"
      className="flex flex-wrap items-center gap-x-2 gap-y-1 rounded-md border border-border bg-card p-3 text-sm"
    >
      평가가 끝났어요.
      {status ? <Badge variant={status.variant}>{status.label}</Badge> : null}
      {read.kind === "ready" ? (
        <span className="text-muted-foreground">
          {`걸린 시간 ${evalDuration(read.value.elapsedMs)}`}
        </span>
      ) : null}
      <Link
        href={`/admin/quality/runs/${publicId}`}
        prefetch={false}
        className={LINK}
      >
        결과 보기
      </Link>
    </p>
  );
}

/**
 * 도는 중인 평가의 지금 자리다. 도는 동안 5초마다 바뀌고 끝나면 결과 줄이 된다(스펙 REQ6).
 * 읽는 사이에 다른 평가가 이어 시작하면 앞 평가는 끝난 것으로 본다.
 *
 * @param onEnded 보고 있던 평가가 끝났을 때 부른다. 부르는 화면이 집계를 다시 읽는다
 */
export function RunningEval({ onEnded }: { onEnded: () => void }) {
  const [read, retry] = useEvalRead<EvalOverview>(readRunning, isRunning);
  const [watched, setWatched] = useState<string | null>(null);
  const [ended, setEnded] = useState<string | null>(null);
  const running = read.kind === "ready" ? read.value.running : null;
  if (
    read.kind === "ready" &&
    watched !== null &&
    watched !== running?.publicId &&
    watched !== ended
  )
    setEnded(watched);
  if (running !== null && running.publicId !== watched)
    setWatched(running.publicId);

  useEffect(() => {
    if (ended !== null) onEnded();
  }, [ended, onEnded]);

  if (read.kind === "failed" || read.kind === "missing")
    return (
      <LoadFailure
        message="도는 중인 평가가 있는지 읽지 못했어요"
        onRetry={retry}
      />
    );
  if (read.kind === "ready" && running !== null)
    return (
      <RunningPlace running={running} readAt={read.readAt} stale={read.stale} />
    );
  if (read.kind === "ready" && watched !== null)
    return <EndedEval key={watched} publicId={watched} />;
  return (
    <p className="text-sm text-muted-foreground">
      {read.kind === "loading"
        ? "도는 중인 평가가 있는지 읽고 있어요."
        : "지금 도는 평가가 없어요."}
    </p>
  );
}
