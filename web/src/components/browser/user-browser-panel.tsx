"use client";

import { useCallback, useEffect, useRef, useState } from "react";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { EmptyState } from "@/components/ui/empty-state";
import { ListSkeleton, LoadFailure } from "@/components/ui/page-state";
import { Notice } from "@/components/ui/notice";
import { describeFailure } from "@/components/error-message";
import { AgentControlSwitch } from "@/components/browser/agent-control-switch";
import { BrowserScreen } from "@/components/browser/browser-screen";
import { DeleteBrowserDialog } from "@/components/browser/delete-browser-dialog";
import {
  browserAction,
  browserCanStart,
  browserFailureNote,
  browserStatusView,
  fetchBrowser,
  type BrowserAction,
  type BrowserView,
} from "@/lib/browser-api";

/** 켜거나 끄는 동안 상태를 다시 읽는 간격이다. */
const POLL_MS = 2_000;

/**
 * 상태 변경 요청을 이 시간 안에 받지 못하면 진행 중 표시를 푼다.
 * 서버 켜기 제한(30초)보다 길게 잡아, 느린 켜기는 끊지 않고 응답이 없는 요청만 푼다.
 */
const ACTION_WAIT_MS = 60_000;

const BUSY_TEXT = "이미 처리 중이에요. 잠시만 기다려 주세요.";

const LOADING_TEXT: Record<BrowserAction, string> = {
  create: "만드는 중…",
  start: "켜는 중…",
  stop: "끄는 중…",
  delete: "지우는 중…",
};

/** 상태를 읽는다. 읽지 못하면 `null` 이다. */
async function readView(): Promise<BrowserView | null> {
  try {
    const response = await fetchBrowser();
    return response.ok ? ((await response.json()) as BrowserView) : null;
  } catch {
    return null;
  }
}

/** 다시 읽은 상태다. 읽지 못하면 지금 그린 상태를 둔다. */
function keepView(setView: (view: BrowserView) => void) {
  return (next: BrowserView | null) => {
    if (next !== null) setView(next);
  };
}

/** 상태를 아직 그릴 수 없을 때의 안내다. */
function notReady(
  view: BrowserView | null,
  loadError: boolean,
  onRetry: () => void,
) {
  if (view === null && loadError) {
    return (
      <LoadFailure message="브라우저 상태를 읽지 못했어요." onRetry={onRetry} />
    );
  }
  if (view === null) {
    return <ListSkeleton />;
  }
  return <Notice variant="info">아직 준비 중이에요.</Notice>;
}

/**
 * 사용자 한 사람의 브라우저를 만들고, 켜고, 끄고, 지운다. 오류 코드는 그리지 않는다.
 * 켜져 있거나 꺼져 있으면 로그인 화면을 연다. `startUrl` 과 `startTab` 은 이 페이지에서 처음 연 화면에만 쓴다.
 */
export function UserBrowserPanel({
  startUrl,
  startTab = null,
}: {
  startUrl: string | null;
  startTab?: string | null;
}) {
  const [view, setView] = useState<BrowserView | null>(null);
  const [loadError, setLoadError] = useState(false);
  const [pending, setPending] = useState<BrowserAction | null>(null);
  const pendingRef = useRef<BrowserAction | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [confirming, setConfirming] = useState(false);
  const [screen, setScreen] = useState(false);
  const [startUsed, setStartUsed] = useState(false);

  function apply(next: BrowserView | null) {
    if (next === null) setLoadError(true);
    else {
      setView(next);
      setLoadError(false);
    }
  }

  useEffect(() => {
    void readView().then(apply);
  }, []);

  // 화면을 열면 Control Plane 이 브라우저를 켜므로 상태를 다시 읽는다.
  const reread = useCallback(() => void readView().then(keepView(setView)), []);

  const status = view?.exists ? view.status : undefined;
  const moving = status === "STARTING" || status === "STOPPING";

  // 켜거나 끄는 동안은 응답이 올 때마다 다음 읽기를 건다.
  useEffect(() => {
    if (!moving) return;
    const timer = setTimeout(() => void readView().then(apply), POLL_MS);
    return () => clearTimeout(timer);
  }, [moving, view]);

  async function run(action: BrowserAction) {
    // 비활성 단추는 누름이 핸들러에 닿지 않아 요청도 오류도 없다. 진행 중에도 누름을 받고, 이미 보낸 요청은 다시 보내지 않는다.
    if (pendingRef.current !== null) {
      setError(BUSY_TEXT);
      return;
    }
    pendingRef.current = action;
    setPending(action);
    setError(null);
    const controller = new AbortController();
    const timer = window.setTimeout(() => controller.abort(), ACTION_WAIT_MS);
    let failure: string | null = null;
    try {
      const response = await browserAction(action, controller.signal);
      if (!response.ok) failure = await describeFailure(response);
    } catch {
      failure = "요청을 보내지 못했어요. 잠시 뒤 다시 해 주세요.";
    } finally {
      window.clearTimeout(timer);
      apply(await readView());
      pendingRef.current = null;
      setPending(null);
      setConfirming(false);
      setError(failure);
    }
  }

  if (view === null || !view.enabled)
    return notReady(view, loadError, () => {
      setLoadError(false);
      void readView().then(apply);
    });

  const minutes = Math.max(1, Math.round((view.idleTimeoutSeconds ?? 0) / 60));
  const failureNote =
    status === undefined ? null : browserFailureNote(status, view.lastError);

  return (
    <div className="space-y-4">
      {status === undefined ? (
        <div className="space-y-4">
          <EmptyState
            title="아직 브라우저가 없어요"
            description="브라우저를 만들면 연결에 필요한 사이트에 로그인해 둘 수 있어요."
            action={
              <Button
                onClick={() => void run("create")}
                loading={pending === "create"}
                loadingText={LOADING_TEXT.create}
              >
                브라우저 만들기
              </Button>
            }
          />
          {view.agentControl ? (
            <AgentControlSwitch control={view.agentControl} onChange={apply} />
          ) : null}
        </div>
      ) : (
        <section
          aria-label="내 브라우저 상태"
          className="space-y-3 rounded-md border border-border p-4"
        >
          <div className="flex flex-wrap items-center gap-2">
            <h2 className="font-semibold">상태</h2>
            <Badge
              variant={browserStatusView(status, view.lastError).variant}
              data-testid="browser-status"
            >
              {browserStatusView(status, view.lastError).label}
            </Badge>
          </div>
          {failureNote ? (
            <p className="text-sm text-muted-foreground">{failureNote}</p>
          ) : null}
          <p className="text-sm text-muted-foreground">
            쓰지 않으면 {minutes}분 뒤 저절로 꺼져요.
          </p>
          <div className="flex flex-wrap gap-2">
            {browserCanStart(status) ? (
              <Button
                aria-busy={pending === "start" || undefined}
                onClick={() => void run("start")}
              >
                {pending === "start" ? LOADING_TEXT.start : "켜기"}
              </Button>
            ) : null}
            {!screen && (status === "RUNNING" || status === "STOPPED") ? (
              <Button
                variant="outline"
                disabled={pending !== null}
                onClick={() => setScreen(true)}
              >
                화면 열기
              </Button>
            ) : null}
            {status === "RUNNING" || status === "FAILED" ? (
              <Button
                variant="outline"
                disabled={pending !== null}
                onClick={() => void run("stop")}
                loading={pending === "stop"}
                loadingText={LOADING_TEXT.stop}
              >
                끄기
              </Button>
            ) : null}
            <Button
              variant="destructive"
              disabled={pending !== null || moving}
              onClick={() => setConfirming(true)}
            >
              지우기
            </Button>
          </div>
          {view.agentControl ? (
            <AgentControlSwitch control={view.agentControl} onChange={apply} />
          ) : null}
        </section>
      )}
      {screen && status !== undefined ? (
        <BrowserScreen
          startUrl={startUsed ? null : startUrl}
          startTab={startUsed ? null : startTab}
          onOpen={reread}
          onClose={() => {
            setScreen(false);
            setStartUsed(true);
          }}
        />
      ) : null}
      {error ? (
        <Notice variant="error" role="alert">
          {error}
        </Notice>
      ) : null}
      {confirming ? (
        <DeleteBrowserDialog
          description="로그인한 사이트에서 모두 로그아웃돼요. 저장한 로그인은 남아요."
          busy={pending === "delete"}
          onCancel={() => setConfirming(false)}
          onConfirm={() => void run("delete")}
        />
      ) : null}
    </div>
  );
}
