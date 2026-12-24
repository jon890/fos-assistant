"use client";

import { useCallback, useEffect, useState } from "react";
import { Button } from "@fos/shared/components/ui/button.tsx";
import { EmptyState } from "@fos/shared/components/ui/empty-state.tsx";
import { Label } from "@fos/shared/components/ui/label.tsx";
import { NativeSelect } from "@fos/shared/components/ui/native-select.tsx";
import { Notice } from "@fos/shared/components/ui/notice.tsx";
import {
  ListSkeleton,
  LoadFailure,
} from "@fos/shared/components/ui/page-state.tsx";
import { describeAdminError } from "@fos/shared/components/error-message.ts";
import { QualityScenarioRow } from "./quality-scenario-row.tsx";
import {
  fetchScenarioRuns,
  fetchScenarios,
  startScenarioRun,
  type ScenarioDefinition,
  type ScenarioRun,
  type ScenarioRunPage,
} from "../../../lib/quality-api.ts";

/** 도는 실행이 있을 때 목록을 다시 읽는 간격이다. 단계 하나가 보통 1~5분이라 15초면 충분하다. */
const POLL_MS = 15_000;

type Loaded = {
  scenarios: ScenarioDefinition[];
  runs: readonly ScenarioRun[];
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
  const [scenarios, page] = await Promise.all([
    readJson<ScenarioDefinition[]>(fetchScenarios()),
    readJson<ScenarioRunPage>(fetchScenarioRuns()),
  ]);
  if (scenarios === null || page === null) return null;
  return { scenarios, runs: page.items, nextCursor: page.nextCursor };
}

/** 다시 읽은 첫 쪽을 지금 목록에 합친다. 「더 보기」 로 펼친 뒤쪽 기록은 남긴다. */
function merged(current: Loaded, page: ScenarioRunPage): Loaded {
  const fresh = new Set(page.items.map((run) => run.publicId));
  const older = current.runs.filter((run) => !fresh.has(run.publicId));
  return {
    ...current,
    runs: [...page.items, ...older],
    nextCursor: older.length > 0 ? current.nextCursor : page.nextCursor,
  };
}

function appended(current: Loaded, page: ScenarioRunPage): Loaded {
  const seen = new Set(current.runs.map((run) => run.publicId));
  return {
    ...current,
    runs: [
      ...current.runs,
      ...page.items.filter((run) => !seen.has(run.publicId)),
    ],
    nextCursor: page.nextCursor,
  };
}

/** 시작 요청의 결과를 안내 한 줄로 바꾼다. 202 는 새로 시작, 200 은 이미 도는 같은 시나리오다. */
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
          ? "시나리오를 시작했어요. 단계를 차례로 돌려요."
          : "이미 같은 시나리오가 돌고 있어요. 끝나면 결과가 여기에 보여요.",
    };
  } catch {
    return { error: true, text: "요청을 처리하지 못했어요." };
  }
}

/**
 * 시나리오 실행의 읽기와 다시 읽기다. 도는 실행이 있으면 끝날 때까지 첫 쪽만 다시 읽는다.
 * 다시 읽기가 실패해도 지금 그림을 두고 다음 차례를 건다.
 */
function useScenarioRuns() {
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

  const running = loaded?.runs.find((run) => run.status === "RUNNING") ?? null;
  const isRunning = running !== null;
  useEffect(() => {
    if (!isRunning) return;
    let cancelled = false;
    const timer = setTimeout(() => {
      void readJson<ScenarioRunPage>(fetchScenarioRuns()).then((page) => {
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
    const page = await readJson<ScenarioRunPage>(fetchScenarioRuns(cursor));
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
 * 관리자 「품질」 화면의 셋째 칸, 시나리오 실행 기록과 「지금 돌리기」 다(docs/features/admin/scenario-checks/spec.md 의 REQ5, REQ6).
 *
 * <p>목록에서 시나리오 하나를 골라 시작한다. 도는 실행이 있으면 단추를 막고 그 줄로 가는 길을 보인다.
 */
export function QualityScenarios({ ready }: { ready: boolean }) {
  const { loaded, failed, running, loadingMore, reload, more } =
    useScenarioRuns();
  const [chosen, setChosen] = useState("");
  const [busy, setBusy] = useState(false);
  const [message, setMessage] = useState<Message | null>(null);
  const selected = loaded?.scenarios.some((scenario) => scenario.id === chosen)
    ? chosen
    : (loaded?.scenarios[0]?.id ?? "");

  async function start() {
    setBusy(true);
    setMessage(null);
    setMessage(await startOutcome(startScenarioRun(selected)));
    setBusy(false);
    reload();
  }

  async function readMore(cursor: string) {
    if (!(await more(cursor)))
      setMessage({ error: true, text: "다음 기록을 불러오지 못했어요." });
  }

  return (
    <section aria-labelledby="quality-scenarios" className="space-y-3">
      <h2 id="quality-scenarios" className="text-base font-semibold">
        시나리오
      </h2>
      {loaded !== null && loaded.scenarios.length > 0 ? (
        <div className="flex flex-wrap items-end gap-x-2 gap-y-3">
          <div className="min-w-0 flex-1 space-y-1 sm:max-w-sm">
            <Label htmlFor="quality-scenario-pick">시나리오</Label>
            <NativeSelect
              id="quality-scenario-pick"
              value={selected}
              onChange={(event) => setChosen(event.target.value)}
            >
              {loaded.scenarios.map((scenario) => (
                <option key={scenario.id} value={scenario.id}>
                  {`${scenario.title} · ${scenario.stepCount}단계`}
                </option>
              ))}
            </NativeSelect>
          </div>
          <Button
            size="sm"
            loading={busy}
            loadingText="시작하는 중…"
            disabled={busy || running !== null || !ready}
            onClick={() => void start()}
          >
            시나리오 시작
          </Button>
        </div>
      ) : null}
      {!ready ? (
        <Notice variant="info" role="status">
          평가 사용자 준비가 덜 끝나 시나리오를 시작할 수 없어요. 위의 준비
          칸에서 빠진 것을 채워 주세요.
        </Notice>
      ) : null}
      {running !== null ? (
        <Notice variant="info" role="status">
          시나리오가 돌고 있어요.{" "}
          <a
            href={`#scenario-run-${running.publicId}`}
            className="underline underline-offset-4"
          >
            도는 실행 보기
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
        <LoadFailure
          message="시나리오 기록을 불러오지 못했어요"
          onRetry={reload}
        />
      ) : loaded === null ? (
        <ListSkeleton />
      ) : loaded.runs.length === 0 ? (
        <EmptyState
          title="아직 시나리오 기록이 없어요"
          description="시나리오를 골라 「시나리오 시작」 을 누르면 단계별 결과가 여기에 보여요."
        />
      ) : (
        <ul className="space-y-2">
          {loaded.runs.map((run) => (
            <QualityScenarioRow key={run.publicId} run={run} />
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
    </section>
  );
}
