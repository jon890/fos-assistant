"use client";

import Link from "next/link";
import { useCallback, useEffect, useState } from "react";
import { Button } from "@fos/shared/components/ui/button.tsx";
import { EmptyState } from "@fos/shared/components/ui/empty-state.tsx";
import { Notice } from "@fos/shared/components/ui/notice.tsx";
import {
  ListSkeleton,
  LoadFailure,
} from "@fos/shared/components/ui/page-state.tsx";
import { QualityEvalRow } from "./quality-eval-row.tsx";
import { QualityEvalStart } from "./quality-eval-start.tsx";
import {
  fetchEvalBundles,
  fetchQualityEval,
  fetchQualityEvals,
  startQualityEval,
  type EvalBundle,
  type QualityEval,
  type QualityEvalPage,
} from "../../lib/quality-api.ts";
import { readJson } from "../../lib/read-json.ts";
import {
  readEvalReceipt,
  startOutcome,
  type QualityEvalMessage,
} from "../../lib/quality-eval-outcome.ts";

/** 도는 평가가 있을 때 목록을 다시 읽는 간격이다. 문항 하나가 보통 1~5분이라 15초면 충분하다. */
const POLL_MS = 15_000;

type Loaded = {
  bundles: EvalBundle[];
  evals: readonly QualityEval[];
  nextCursor: string | null;
};

async function readFirst(): Promise<Loaded | null> {
  const [bundles, page] = await Promise.all([
    readJson<EvalBundle[]>(fetchEvalBundles()),
    readJson<QualityEvalPage>(fetchQualityEvals()),
  ]);
  if (bundles === null || page === null) return null;
  return { bundles, evals: page.items, nextCursor: page.nextCursor };
}

/** 다시 읽은 첫 쪽을 지금 목록에 합친다. 「더 보기」 로 펼친 뒤쪽 기록은 남긴다. */
function merged(current: Loaded, page: QualityEvalPage): Loaded {
  const fresh = new Set(page.items.map((item) => item.publicId));
  const older = current.evals.filter((item) => !fresh.has(item.publicId));
  return {
    ...current,
    evals: [...page.items, ...older],
    nextCursor: older.length > 0 ? current.nextCursor : page.nextCursor,
  };
}

function appended(current: Loaded, page: QualityEvalPage): Loaded {
  const seen = new Set(current.evals.map((item) => item.publicId));
  return {
    ...current,
    evals: [
      ...current.evals,
      ...page.items.filter((item) => !seen.has(item.publicId)),
    ],
    nextCursor: page.nextCursor,
  };
}

/**
 * 평가 기록의 읽기와 다시 읽기다. 도는 평가가 있으면 끝날 때까지 첫 쪽만 다시 읽는다.
 * 다시 읽기가 실패해도 지금 그림을 두고 다음 차례를 건다.
 */
function useQualityEvals() {
  const [loaded, setLoaded] = useState<Loaded | null>(null);
  const [failed, setFailed] = useState(false);
  const [attempt, setAttempt] = useState(0);
  const [pollTick, setPollTick] = useState(0);
  const [loadingMore, setLoadingMore] = useState(false);

  useEffect(() => {
    let cancelled = false;
    void readFirst().then((next) => {
      if (cancelled) return;
      if (next === null) setFailed(true);
      else setLoaded(next);
    });
    return () => {
      cancelled = true;
    };
  }, [attempt]);

  const running =
    loaded?.evals.find((item) => item.status === "RUNNING") ?? null;
  const isRunning = running !== null;
  useEffect(() => {
    if (!isRunning) return;
    let cancelled = false;
    const timer = setTimeout(() => {
      void readJson<QualityEvalPage>(fetchQualityEvals()).then((page) => {
        if (cancelled) return;
        if (page !== null)
          setLoaded((current) =>
            current === null ? current : merged(current, page),
          );
        setPollTick((value) => value + 1);
      });
    }, POLL_MS);
    return () => {
      cancelled = true;
      clearTimeout(timer);
    };
  }, [isRunning, pollTick]);

  const reload = useCallback(() => {
    setFailed(false);
    setAttempt((value) => value + 1);
  }, []);

  async function more(cursor: string): Promise<boolean> {
    if (loadingMore) return true;
    setLoadingMore(true);
    const page = await readJson<QualityEvalPage>(fetchQualityEvals(cursor));
    setLoadingMore(false);
    if (page === null) return false;
    setLoaded((current) =>
      current === null ? current : appended(current, page),
    );
    return true;
  }

  return { loaded, failed, running, loadingMore, reload, more };
}

/**
 * 품질의 「실행 기록」 탭의 평가 기록과 「지금 돌리기」 다(docs/features/admin/agent-quality/design.md 의 「화면」).
 *
 * <p>도는 평가가 있으면 단추를 막고 「평가가 돌고 있다」 와 그 평가의 화면으로 가는 길을 보인다.
 */
export function QualityEvals() {
  const { loaded, failed, running, loadingMore, reload, more } =
    useQualityEvals();
  const [open, setOpen] = useState(false);
  const [busy, setBusy] = useState(false);
  const [message, setMessage] = useState<QualityEvalMessage | null>(null);
  const [moreFailed, setMoreFailed] = useState(false);
  const receipt = message?.receipt;
  const listed = loaded?.evals.find(
    (item) => item.publicId === receipt?.publicId,
  );
  const pendingReceipt =
    receipt?.status === "RUNNING" && (!listed || listed.status === "RUNNING");
  const uncertain = message?.uncertain === true;
  const blocked = busy || running !== null || pendingReceipt || uncertain;
  const titles = Object.fromEntries(
    (loaded?.bundles ?? []).map((bundle) => [bundle.id, bundle.title]),
  );

  async function start(bundles: string[], tier: string | null) {
    setBusy(true);
    setMessage(null);
    const outcome = await startOutcome(
      startQualityEval(bundles, tier),
      "여기에",
    );
    setMessage(outcome);
    setOpen(false);
    reload();
    if (outcome.receipt) {
      const observed = await readEvalReceipt(
        fetchQualityEval(outcome.receipt.publicId),
        outcome.receipt.publicId,
      );
      if (observed) setMessage({ ...outcome, receipt: observed });
    }
    setBusy(false);
  }

  async function refreshReceipt() {
    if (!receipt) {
      reload();
      return;
    }
    setBusy(true);
    const observed = await readEvalReceipt(
      fetchQualityEval(receipt.publicId),
      receipt.publicId,
    );
    if (observed)
      setMessage((current) =>
        current?.receipt?.publicId === observed.publicId
          ? { ...current, receipt: observed }
          : current,
      );
    setBusy(false);
    reload();
  }

  async function readMore(cursor: string) {
    setMoreFailed(!(await more(cursor)));
  }

  return (
    <section aria-labelledby="quality-evals" className="space-y-3">
      <div className="flex flex-wrap items-center justify-between gap-x-2 gap-y-3">
        <h2 id="quality-evals" className="text-base font-semibold">
          평가 기록
        </h2>
        {loaded !== null ? (
          <Button size="sm" disabled={blocked} onClick={() => setOpen(true)}>
            지금 돌리기
          </Button>
        ) : null}
      </div>
      {running !== null ? (
        <Notice variant="info" role="status">
          평가가 돌고 있어요.{" "}
          <Link
            href={`/admin/quality/runs/${running.publicId}`}
            prefetch={false}
            className="underline underline-offset-4"
          >
            도는 평가 보기
          </Link>
        </Notice>
      ) : null}
      {message ? (
        <Notice
          variant={message.error ? "error" : "info"}
          role={message.error ? "alert" : "status"}
        >
          {receipt && !pendingReceipt
            ? "접수된 평가가 끝났어요."
            : message.text}
          {receipt ? (
            <>
              {" "}
              <Link
                href={`/admin/quality/runs/${receipt.publicId}`}
                prefetch={false}
                className="underline underline-offset-4"
              >
                접수된 평가 보기
              </Link>{" "}
              {pendingReceipt ? "평가 진행 중" : "평가 종료"}
            </>
          ) : null}
          {receipt || uncertain ? (
            <Button
              variant="outline"
              size="sm"
              disabled={busy}
              onClick={() => void refreshReceipt()}
            >
              기록 다시 확인
            </Button>
          ) : null}
        </Notice>
      ) : null}
      {moreFailed ? (
        <Notice variant="error" role="alert">
          다음 기록을 불러오지 못했어요.
        </Notice>
      ) : null}
      {failed ? (
        <LoadFailure message="평가 기록을 불러오지 못했어요" onRetry={reload} />
      ) : loaded === null ? (
        <ListSkeleton />
      ) : loaded.evals.length === 0 && (receipt || uncertain) ? (
        <p className="text-sm text-muted-foreground">
          목록에는 아직 확인된 평가가 없어요.
        </p>
      ) : loaded.evals.length === 0 ? (
        <EmptyState
          title="아직 평가 기록이 없어요"
          description="「지금 돌리기」 로 평가 묶음을 돌리면 결과가 여기에 보여요."
        />
      ) : (
        <ul className="space-y-2">
          {loaded.evals.map((evaluation) => (
            <QualityEvalRow
              key={evaluation.publicId}
              evaluation={evaluation}
              titles={titles}
            />
          ))}
        </ul>
      )}
      {loaded?.nextCursor ? (
        <Button
          variant="outline"
          size="sm"
          loading={loadingMore}
          loadingText="불러오는 중…"
          onClick={() => void readMore(loaded.nextCursor!)}
        >
          더 보기
        </Button>
      ) : null}
      {loaded !== null && open ? (
        <QualityEvalStart
          open={open}
          bundles={loaded.bundles}
          busy={busy}
          onOpenChange={setOpen}
          onStart={(bundles, tier) => void start(bundles, tier)}
        />
      ) : null}
    </section>
  );
}
