"use client";

import { useCallback, useEffect, useState } from "react";
import { describeError } from "@/components/error-message";
import { Button } from "@/components/ui/button";
import { Notice } from "@/components/ui/notice";
import { formatWhen } from "@/lib/format";
import {
  describeBlocker,
  describeLastCheck,
  fetchProactiveCheckStatus,
  START_FAILURES,
  startProactiveCheck,
  type ProactiveCheckStatus,
} from "@/lib/proactive-check";
import { AgentEventWatchSection } from "./agent-event-watch-section";
import { AgentProactiveScheduleSection } from "./agent-proactive-schedule-section";

type Props = {
  code: string;
  initialStatus: ProactiveCheckStatus;
};

type ErrorPayload = { code?: string; message?: string };

/** 마지막 살펴보기가 도는 동안 상태를 다시 읽는 간격이다. */
const RELOAD_INTERVAL_MS = 5_000;

const STARTED_NOTICE = "살펴보는 중이에요. 끝나면 기본 대화에 남겨요";

const DONE_NOTICE = "살펴봤어요. 알릴 것이 있으면 기본 대화에 남겼어요";

/**
 * 먼저 살펴보기를 시작하는 절이다. 할 수 없을 때는 까닭마다 할 일을 보인다.
 *
 * <p>시작이 `PROACTIVE_CHECK_UNAVAILABLE` 로 거절되면 응답에 까닭이 없으므로 상태를 다시 읽어 그린다.
 * 시작하면 이 화면에 머물러 안내를 보이고, 살펴보기가 도는 동안 상태를 다시 읽는다. 결과는 기본 대화의 요약 줄로 남는다.
 */
export function AgentProactiveCheckSection({ code, initialStatus }: Props) {
  const [status, setStatus] = useState(initialStatus);
  const [starting, setStarting] = useState(false);
  const [started, setStarted] = useState(false);
  // 시작이 받아들여졌지만 아직 이번 살펴보기를 담은 상태를 읽지 못했다. 그동안은 도는 중으로 보고 계속 다시 읽는다
  const [unconfirmed, setUnconfirmed] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const reload = useCallback(async (): Promise<string | null> => {
    try {
      const response = await fetchProactiveCheckStatus(code);
      if (!response.ok) {
        const payload = (await response
          .json()
          .catch(() => ({}))) as ErrorPayload;
        return describeError(
          payload.code ?? "INTERNAL_ERROR",
          payload.message ?? "상태를 읽지 못했어요.",
        );
      }
      setStatus((await response.json()) as ProactiveCheckStatus);
      return null;
    } catch {
      return describeError("HERMES_UNAVAILABLE", "연결할 수 없어요.");
    }
  }, [code]);

  const running = unconfirmed || status.lastCheck?.status === "RUNNING";
  // 다시 읽기를 마친 횟수다. 읽지 못해 상태가 그대로여도 다음 읽기를 예약하게 한다
  const [reloads, setReloads] = useState(0);
  useEffect(() => {
    if (!running) return;
    // 도는 동안만 다시 읽는다. 화면을 떠나면 예약을 지운다
    const timer = setTimeout(() => {
      void reload()
        .then((failure) => {
          // 시작 뒤 저장된 줄을 읽었으니 이제 상태가 이번 살펴보기를 가리킨다
          if (failure === null) setUnconfirmed(false);
        })
        .finally(() => setReloads((count) => count + 1));
    }, RELOAD_INTERVAL_MS);
    return () => clearTimeout(timer);
  }, [running, reloads, reload]);

  async function start() {
    setStarting(true);
    setStarted(false);
    setError(null);
    try {
      const response = await startProactiveCheck(code);
      if (response.ok) {
        setStarted(true);
        // 시작 직후 한 번 읽어 마지막 살펴보기를 도는 중으로 그린다.
        // 읽지 못하면 이전 상태가 남으므로 도는 중으로 두고 읽을 때까지 다시 읽는다
        const failure = await reload();
        setUnconfirmed(failure !== null);
        setError(failure);
        setStarting(false);
        return;
      }
      const payload = (await response.json().catch(() => ({}))) as ErrorPayload;
      if (payload.code === "PROACTIVE_CHECK_UNAVAILABLE") {
        // 까닭은 응답에 없다. 읽은 상태가 그대로 할 수 있다는 뜻이면 거절 문구를 보인다.
        const failure = await reload();
        setError(failure ?? describeError("PROACTIVE_CHECK_UNAVAILABLE", ""));
      } else {
        setError(
          START_FAILURES[payload.code ?? ""] ??
            describeError(
              payload.code ?? "INTERNAL_ERROR",
              payload.message ?? "요청을 처리하지 못했어요.",
            ),
        );
      }
    } catch {
      setError(describeError("HERMES_UNAVAILABLE", "연결할 수 없어요."));
    }
    setStarting(false);
  }

  const lastCheck = status.lastCheck;
  return (
    <section
      aria-label="먼저 살펴보기"
      className="mt-8 rounded-md border border-border p-4"
    >
      <h2 className="font-semibold">먼저 살펴보기</h2>
      <p className="mt-1 text-sm text-muted-foreground">
        묻지 않아도 에이전트가 새로 알릴 것이 있는지 살펴봐요. 필요한 할 일을
        제안하고, 연결한 서비스에 쓰는 일은 승인을 기다려요.
      </p>
      <div className="mt-4 flex flex-wrap items-center gap-3">
        <Button
          disabled={!status.available}
          loading={starting}
          loadingText="시작하는 중"
          onClick={() => void start()}
        >
          지금 살펴보기
        </Button>
      </div>
      {/* 시작한 뒤 안내를 보이고, 살펴보기가 끝나면 끝났다는 안내로 바꾼다 */}
      {started ? (
        <Notice variant="info" role="status" className="mt-3">
          {running ? STARTED_NOTICE : DONE_NOTICE}
        </Notice>
      ) : null}
      {error ? (
        <Notice variant="error" role="alert" className="mt-3">
          {error}
        </Notice>
      ) : null}
      {status.blockers.length > 0 ? (
        <ul className="mt-3 flex flex-col gap-2">
          {status.blockers.map((blocker) => (
            <li key={blocker.code}>
              <Notice variant="info">{describeBlocker(blocker)}</Notice>
            </li>
          ))}
        </ul>
      ) : null}
      {lastCheck ? (
        <p className="mt-3 text-sm text-muted-foreground">
          마지막 살펴보기{" "}
          {formatWhen(lastCheck.finishedAt ?? lastCheck.startedAt)},{" "}
          {describeLastCheck(lastCheck)}
        </p>
      ) : null}
      <AgentProactiveScheduleSection code={code} />
      <AgentEventWatchSection code={code} />
    </section>
  );
}
