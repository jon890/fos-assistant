"use client";

import { useState } from "react";
import { cn } from "cn";
import { Button } from "@/components/ui/button";
import { describeFailure } from "@/components/error-message";
import { giveBackBrowser } from "@/lib/browser-api";

/**
 * 「돌려주기」 단추다. 사람이 쥔 브라우저를 비서에게 돌려주면 기다리던 일과 멈춘 일을 서버가 이어 간다(browser-lock 스펙 REQ7, REQ8).
 * 기다리는 답, 하위 작업 줄, 멈춘 일의 카드가 함께 쓴다. 멈춘 일의 카드는 그 카드 번호를 보낸다.
 */
export function GiveBackButton({
  handoffId = null,
  onGivenBack,
  className,
}: {
  handoffId?: string | null;
  onGivenBack?: () => void;
  /** 단추를 감싼 줄의 자리(들여쓰기, 위 간격)다 */
  className?: string;
}) {
  const [busy, setBusy] = useState(false);
  const [done, setDone] = useState(false);
  const [error, setError] = useState<string | null>(null);

  async function giveBack() {
    setBusy(true);
    setError(null);
    try {
      const response = await giveBackBrowser(handoffId);
      if (!response.ok) return setError(await describeFailure(response));
      setDone(true);
      onGivenBack?.();
    } catch {
      setError("돌려주지 못했어요. 잠시 뒤 다시 해 주세요.");
    } finally {
      setBusy(false);
    }
  }

  return (
    <span
      className={cn(
        "flex flex-wrap items-center gap-x-2 gap-y-3 text-sm",
        className,
      )}
    >
      <Button
        size="sm"
        variant="outline"
        disabled={busy || done}
        onClick={() => void giveBack()}
      >
        {done ? "돌려줬어요" : "돌려주기"}
      </Button>
      {error ? (
        <span role="alert" className="text-destructive">
          {error}
        </span>
      ) : null}
    </span>
  );
}
