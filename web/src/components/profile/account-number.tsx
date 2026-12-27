"use client";

import { useRef, useState } from "react";
import {
  readAccountFailure,
  type AccountFailure,
} from "@/components/profile/account-failure";
import { useWipeOnLeave } from "@/components/profile/use-wipe-on-leave";
import { Button } from "@/components/ui/button";
import {
  readAccountNumber,
  revealAccountNumber,
  type SavedAccount,
} from "@/lib/saved-accounts";

const FAILED = "번호를 받지 못했어요. 잠시 뒤 다시 해 주세요.";

/**
 * 「번호 보기」 와 「복사」 다. 받은 번호는 React 상태와 속성에 넣지 않고 화면의 글자로만 둔다. 상태에 두면 화면 상태 도구에 보이고, 지운 뒤에도 앞 상태가 잠시
 * 남는다. 숨기거나 화면을 떠나면 글자를 지우고, 오는 중이던 답은 버린다.
 */
export function AccountNumber({
  account,
  onFailed,
}: {
  account: SavedAccount;
  /** 번호를 받지 못했다. 계좌가 그사이 없어졌을 수 있어 까닭은 카드가 보인다 */
  onFailed(failure: AccountFailure): void;
}) {
  const shown = useRef<HTMLSpanElement>(null);
  const request = useRef<AbortController | null>(null);
  const [phase, setPhase] = useState<"HIDDEN" | "LOADING" | "SHOWN">("HIDDEN");
  const [notice, setNotice] = useState<string | null>(null);

  function hide(element: HTMLElement | null) {
    request.current?.abort();
    request.current = null;
    if (element) element.textContent = "";
    setPhase("HIDDEN");
    setNotice(null);
  }
  useWipeOnLeave(shown, hide);

  async function reveal() {
    const controller = new AbortController();
    request.current = controller;
    setPhase("LOADING");
    setNotice(null);
    try {
      const response = await revealAccountNumber(account.id, controller.signal);
      if (!response.ok) {
        const failure = await readAccountFailure(response);
        if (controller.signal.aborted) return;
        setPhase("HIDDEN");
        onFailed(failure);
        return;
      }
      const number = await readAccountNumber(response);
      if (controller.signal.aborted || !shown.current) return;
      shown.current.textContent = number;
      setPhase("SHOWN");
    } catch {
      if (controller.signal.aborted) return;
      setPhase("HIDDEN");
      onFailed({ message: FAILED, unreadable: false });
    }
  }

  async function copy() {
    try {
      await navigator.clipboard.writeText(shown.current?.textContent ?? "");
      setNotice("복사했어요");
    } catch {
      setNotice("복사하지 못했어요");
    }
  }

  return (
    <div className="flex flex-wrap items-center gap-x-3 gap-y-2">
      <span
        ref={shown}
        hidden={phase !== "SHOWN"}
        className="font-medium break-all tabular-nums"
      />
      <Button
        size="sm"
        variant="outline"
        aria-label={`${account.nickname} ${phase === "SHOWN" ? "번호 숨기기" : "번호 보기"}`}
        // 받는 동안 단추를 잠그면 키보드 초점이 빠져, 잠그지 않고 누른 것만 무시한다
        aria-busy={phase === "LOADING" || undefined}
        onClick={() => {
          if (phase === "SHOWN") hide(shown.current);
          else if (phase === "HIDDEN") void reveal();
        }}
      >
        {phase === "SHOWN"
          ? "번호 숨기기"
          : phase === "LOADING"
            ? "받는 중"
            : "번호 보기"}
      </Button>
      {phase === "SHOWN" ? (
        <Button
          size="sm"
          variant="outline"
          aria-label={`${account.nickname} 번호 복사`}
          onClick={() => void copy()}
        >
          복사
        </Button>
      ) : null}
      {notice ? (
        <span role="status" className="text-sm text-muted-foreground">
          {notice}
        </span>
      ) : null}
    </div>
  );
}
