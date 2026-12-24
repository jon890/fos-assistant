"use client";

import { useState } from "react";
import { Button } from "@/components/ui/button";
import {
  expiredLoginText,
  type ExpiredLogin as ExpiredLoginCard,
} from "@/lib/closed-login";
import { touchTarget } from "./touch-target";

/** 다시 열기를 보내고 카드를 다시 읽는다. 다시 눌러야 하면 보일 글, 아니면 null 이다. */
export type ReopenLogin = (handoffId: string) => Promise<string | null>;

/**
 * 시간이 지나 닫힌 로그인 카드의 글과 "다시 열기" 단추다. 답 아래의 줄과 맡긴 일 카드의 단계가 함께 쓴다. 단추는 서버가 다시 열 수 있다고 한 카드에만 있고,
 * 요청을 보내는 동안 막는다. 누른 뒤의 상태는 서버가 다시 준 값으로 그린다(login-card-reopen 설계 "계약").
 */
export function ExpiredLogin({
  login,
  onReopen,
}: {
  /** 어느 카드인지 모르면 null 이고 글만 보인다 */
  login: ExpiredLoginCard | null | undefined;
  onReopen?: ReopenLogin;
}) {
  const [sending, setSending] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const available =
    login?.reopen === "AVAILABLE" && onReopen !== undefined ? login : null;

  async function press(handoffId: string) {
    setSending(true);
    setError(null);
    setError((await onReopen?.(handoffId)) ?? null);
    setSending(false);
  }

  return (
    <>
      <span>{expiredLoginText(login?.siteName, login?.reopen)}</span>
      {available ? (
        <>
          {" "}
          <Button
            type="button"
            variant="link"
            size="xs"
            data-testid="login-reopen"
            aria-label={`${available.siteName ? `${available.siteName} ` : ""}로그인 다시 열기`}
            disabled={sending}
            className={touchTarget}
            onClick={() => void press(available.handoffId)}
          >
            다시 열기
          </Button>
          {error ? (
            <span role="alert" className="block text-destructive">
              {error}
            </span>
          ) : null}
        </>
      ) : null}
    </>
  );
}
