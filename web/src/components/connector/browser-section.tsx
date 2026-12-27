"use client";

import { useEffect, useRef, useState } from "react";
import { AgentControlSwitch } from "@/components/browser/agent-control-switch";
import { COMPACT_BUTTON } from "@/components/connector/compact-button";
import { DeleteBrowserDialog } from "@/components/browser/delete-browser-dialog";
import { describeFailure } from "@/components/error-message";
import { Button } from "@/components/ui/button";
import { Notice } from "@/components/ui/notice";
import {
  logOutBrowser,
  fetchBrowser,
  type BrowserView,
} from "@/lib/browser-api";

/** 칸의 요소 id 다. 알림 줄의 「브라우저 설정」 링크(`/connections#browser`)가 이 자리로 온다. */
export const BROWSER_SECTION_ID = "browser";

/** 켜거나 끄는 중일 때 상태를 다시 읽는 간격이다. */
const POLL_MS = 2_000;

/**
 * 상태를 읽는다. 읽지 못하면 `null` 이다.
 */
async function readView(): Promise<BrowserView | null> {
  try {
    const response = await fetchBrowser();
    return response.ok ? ((await response.json()) as BrowserView) : null;
  } catch {
    return null;
  }
}

/**
 * 「외부 서비스 연결」 화면 아래의 브라우저 칸이다. 「에이전트가 이 브라우저를 쓰게 하기」 스위치와 「모든 사이트에서 로그아웃」 만 둔다.
 * 브라우저를 만들고 켜고 끄는 단추는 없다. 비서가 필요할 때 저절로 켜고 쓰지 않으면 저절로 끈다(handoff-screen 스펙 REQ10).
 * 머리와 id 는 읽기 전부터 그려 링크가 닿을 자리를 두고, 기능이 꺼져 있으면 읽은 뒤 칸을 지운다. `ready` 는 위 목록을 다 읽었는지다.
 * 주소가 `#browser` 면 위 목록과 이 칸을 다 읽은 뒤 한 번 이 자리로 옮긴다. 읽는 동안 위 목록이 길어져 자리가 밀리기 때문이다.
 */
export function BrowserSection({ ready }: { ready: boolean }) {
  const [view, setView] = useState<BrowserView | null | undefined>(undefined);
  const [confirming, setConfirming] = useState(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const sectionRef = useRef<HTMLElement>(null);
  const moved = useRef(false);

  useEffect(() => {
    void readView().then(setView);
  }, []);

  const status = view?.exists ? view.status : undefined;
  const moving = status === "STARTING" || status === "STOPPING";

  // 비서가 켜거나 저절로 끄는 중에 열면 끝날 때까지 다시 읽는다. 읽지 못한 번은 앞 상태를 둔다.
  useEffect(() => {
    if (!moving) return;
    const timer = setTimeout(
      () =>
        void readView().then((next) => {
          if (next !== null) setView(next);
        }),
      POLL_MS,
    );
    return () => clearTimeout(timer);
  }, [moving, view]);

  useEffect(() => {
    if (moved.current || !ready || view === undefined) return;
    if (window.location.hash !== `#${BROWSER_SECTION_ID}`) return;
    moved.current = true;
    sectionRef.current?.scrollIntoView({ block: "start" });
  }, [ready, view]);

  async function logOut() {
    setBusy(true);
    setError(null);
    try {
      const response = await logOutBrowser();
      if (!response.ok) setError(await describeFailure(response));
    } catch {
      setError("요청을 보내지 못했어요. 잠시 뒤 다시 해 주세요.");
    }
    const next = await readView();
    if (next !== null) setView(next);
    setBusy(false);
    setConfirming(false);
  }

  if (view?.enabled === false) return null;

  return (
    <section
      ref={sectionRef}
      id={BROWSER_SECTION_ID}
      aria-labelledby="browser-section-title"
      data-testid="browser-section"
      className="scroll-mt-4 space-y-3"
    >
      <h2 id="browser-section-title" className="text-lg font-semibold">
        브라우저
      </h2>
      {view === null ? (
        <Notice variant="error" role="alert">
          브라우저 상태를 읽지 못했어요.{" "}
          <Button
            variant="link"
            onClick={() => {
              setView(undefined);
              void readView().then(setView);
            }}
          >
            다시 읽기
          </Button>
        </Notice>
      ) : view === undefined ? null : (
        <div className="space-y-4 rounded-lg border border-border bg-card p-4">
          {view.agentControl ? (
            <AgentControlSwitch
              control={view.agentControl}
              onChange={setView}
            />
          ) : null}
          <div className="space-y-1">
            <Button
              variant="outline"
              className={COMPACT_BUTTON}
              disabled={!view.exists || moving || busy}
              onClick={() => setConfirming(true)}
            >
              모든 사이트에서 로그아웃
            </Button>
            <p className="text-sm text-muted-foreground">
              비서가 쓰는 브라우저에 로그인해 둔 사이트에서 모두 로그아웃해요.
              저장한 로그인은 남아요.
            </p>
          </div>
        </div>
      )}
      {error ? (
        <Notice variant="error" role="alert">
          {error}
        </Notice>
      ) : null}
      {confirming ? (
        <DeleteBrowserDialog
          title="모든 사이트에서 로그아웃할까요?"
          description="로그인한 사이트에서 모두 로그아웃돼요. 저장한 로그인은 남아요."
          confirmLabel="로그아웃"
          busyLabel="로그아웃하는 중…"
          busy={busy}
          onCancel={() => setConfirming(false)}
          onConfirm={() => void logOut()}
        />
      ) : null}
    </section>
  );
}
