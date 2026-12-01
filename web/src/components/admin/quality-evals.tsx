"use client";

import { useCallback, useEffect, useState } from "react";
import { Button } from "@/components/ui/button";
import { EmptyState } from "@/components/ui/empty-state";
import { Notice } from "@/components/ui/notice";
import { ListSkeleton, LoadFailure } from "@/components/ui/page-state";
import { describeAdminError } from "@/components/error-message";
import { QualityEvalRow } from "@/components/admin/quality-eval-row";
import { QualityEvalStart } from "@/components/admin/quality-eval-start";
import {
  fetchEvalBundles,
  fetchQualityEvals,
  startQualityEval,
  type EvalBundle,
  type QualityEval,
  type QualityEvalPage,
} from "@/lib/quality-api";

/** 도는 평가가 있을 때 목록을 다시 읽는 간격이다. 문항 하나가 보통 1~5분이라 15초면 충분하다. */
const POLL_MS = 15_000;

type Loaded = {
  bundles: EvalBundle[];
  evals: QualityEval[];
  nextCursor: string | null;
};

type Message = { error: boolean; text: string };

async function readJson<T>(response: Promise<Response>): Promise<T | null> {
  try {
    const resolved = await response;
    return resolved.ok ? ((await resolved.json()) as T) : null;
  } catch {
    return null;
  }
}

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

/** 시작 요청의 결과를 안내 한 줄로 바꾼다. 202 는 새로 시작, 200 은 이미 도는 평가다. */
async function startOutcome(request: Promise<Response>): Promise<Message> {
  try {
    const response = await request;
    const payload = (await response.json().catch(() => ({}))) as {
      code?: string;
      message?: string;
    };
    if (!response.ok) {
      return {
        error: true,
        text: describeAdminError(
          payload.code ?? "INTERNAL_ERROR",
          payload.message ?? "요청을 처리하지 못했어요.",
        ),
      };
    }
    return {
      error: false,
      text:
        response.status === 202
          ? "평가를 시작했어요. 문항을 차례로 돌려요."
          : "이미 평가가 돌고 있어요. 끝나면 결과가 여기에 보여요.",
    };
  } catch {
    return { error: true, text: "요청을 처리하지 못했어요." };
  }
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
 * 관리자 「품질」 화면의 둘째 칸, 평가 기록과 「지금 돌리기」 다(docs/features/admin/agent-quality/design.md 의 「화면」).
 *
 * <p>도는 평가가 있으면 단추를 막고 「평가가 돌고 있다」 와 그 줄로 가는 길을 보인다.
 */
export function QualityEvals() {
  const { loaded, failed, running, loadingMore, reload, more } =
    useQualityEvals();
  const [open, setOpen] = useState(false);
  const [busy, setBusy] = useState(false);
  const [message, setMessage] = useState<Message | null>(null);
  const titles = Object.fromEntries(
    (loaded?.bundles ?? []).map((bundle) => [bundle.id, bundle.title]),
  );

  async function start(bundles: string[], tier: string | null) {
    setBusy(true);
    setMessage(null);
    setMessage(await startOutcome(startQualityEval(bundles, tier)));
    setBusy(false);
    setOpen(false);
    reload();
  }

  async function readMore(cursor: string) {
    if (!(await more(cursor)))
      setMessage({ error: true, text: "다음 기록을 불러오지 못했어요." });
  }

  return (
    <section aria-labelledby="quality-evals" className="space-y-3">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <h2 id="quality-evals" className="text-base font-semibold">
          평가 기록
        </h2>
        {loaded !== null ? (
          <Button
            size="sm"
            disabled={busy || running !== null}
            onClick={() => setOpen(true)}
          >
            지금 돌리기
          </Button>
        ) : null}
      </div>
      {running !== null ? (
        <Notice variant="info" role="status">
          평가가 돌고 있어요.{" "}
          <a
            href={`#eval-${running.publicId}`}
            className="underline underline-offset-4"
          >
            도는 평가 보기
          </a>
        </Notice>
      ) : null}
      {message ? (
        <Notice
          variant={message.error ? "error" : "info"}
          role={message.error ? "alert" : "status"}
        >
          {message.text}
        </Notice>
      ) : null}
      {failed ? (
        <LoadFailure message="평가 기록을 불러오지 못했어요" onRetry={reload} />
      ) : loaded === null ? (
        <ListSkeleton />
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
