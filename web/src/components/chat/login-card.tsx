"use client";

import { useEffect, useRef, useState } from "react";
import { BrowserScreen } from "@/components/browser/browser-screen";
import { Button } from "@/components/ui/button";
import { Notice } from "@/components/ui/notice";
import {
  handoffActions,
  type Handoff,
  type HandoffAction,
} from "@/lib/handoff";

const noop = () => {};

export function LoginCard({
  conversationId,
  handoff,
  jump,
  jumpFromNotice,
  screenOpen,
  error,
  onScreenChange,
  onDone,
}: {
  conversationId: string;
  handoff: Handoff;
  jump?: boolean;
  jumpFromNotice?: boolean;
  screenOpen: boolean;
  error?: string;
  onScreenChange: (open: boolean) => void;
  onDone: (handoff: Handoff, action: HandoffAction) => void;
}) {
  const card = useRef<HTMLElement>(null);
  const [screenKey, setScreenKey] = useState(0);
  const [done, stop] = handoffActions("LOGIN");
  const close = () => onScreenChange(false);

  useEffect(() => {
    if (jump) card.current?.scrollIntoView({ block: "nearest" });
  }, [jump]);

  useEffect(() => {
    if (jumpFromNotice) card.current?.scrollIntoView({ block: "nearest" });
  }, [jumpFromNotice]);

  return (
    <section
      ref={card}
      data-testid="login-card"
      className="mt-2 space-y-2 rounded-lg border border-border bg-card p-3 text-card-foreground"
    >
      <div>
        <h3 className="text-sm font-semibold">로그인이 필요해요</h3>
        <p className="text-xs text-muted-foreground">
          {handoff.connectorTitle}
        </p>
      </div>
      {!screenOpen && error ? <Notice variant="error">{error}</Notice> : null}
      {screenOpen ? (
        <div
          data-testid="login-card-screen"
          className="fixed inset-0 z-50 space-y-2 overflow-auto bg-background p-3 lg:static lg:bg-transparent lg:p-0"
        >
          <BrowserScreen
            key={screenKey}
            startUrl={null}
            startTab={handoff.tab}
            conversationId={conversationId}
            onOpen={noop}
            onClose={close}
            onReopen={() => setScreenKey((value) => value + 1)}
          />
          {error ? <Notice variant="error">{error}</Notice> : null}
          <div className="flex flex-wrap gap-2">
            <Button size="sm" onClick={() => onDone(handoff, done)}>
              {done.label}
            </Button>
            <Button
              size="sm"
              variant="ghost"
              onClick={() => onDone(handoff, stop)}
            >
              {stop.label}
            </Button>
          </div>
        </div>
      ) : (
        <div className="flex flex-wrap gap-2">
          <Button size="sm" onClick={() => onScreenChange(true)}>
            화면 보기
          </Button>
          <Button
            size="sm"
            variant="ghost"
            onClick={() => onDone(handoff, stop)}
          >
            {stop.label}
          </Button>
        </div>
      )}
    </section>
  );
}
