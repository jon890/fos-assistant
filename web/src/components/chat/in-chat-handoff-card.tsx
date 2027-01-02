"use client";

import type { Handoff, HandoffAction } from "@/lib/handoff";
import { ConnectionCard } from "./connection-card";
import { LoginCard } from "./login-card";
import type { FinishEnd } from "./use-auto-finish";
import { SimpleAuthCard } from "./simple-auth-card";
import type { LoginShared } from "./use-login-share";

/**
 * 답 아래에 그리는 넘기기 카드를 단계로 고른다. 연결 칸은 연결 카드, 간편인증은 간편인증 카드, 로그인은 로그인 카드다
 * (`inChatHandoff` 가 고른 단계만 온다).
 */
export function InChatHandoffCard({
  conversationId,
  handoff,
  jump,
  jumpFromNotice,
  screenOpen,
  shared,
  error,
  errorCode,
  onErrorClear,
  onActed,
  onScreenChange,
  onDone,
}: {
  conversationId: string;
  handoff: Handoff;
  /** 펼치라는 신호다. 그 넘기기의 열쇠일 때만 값이 있다 */
  jump: string | null;
  jumpFromNotice: boolean;
  screenOpen: boolean;
  shared: LoginShared;
  error: string | undefined;
  /** 닫기가 거절된 오류 코드다. 로그인 카드가 이어서 할 단추를 보일지 정한다 */
  errorCode: string | undefined;
  /** 로그인 카드가 거절 뒤 서버의 새 끝을 받아 지난 오류를 지울 때 부른다 */
  onErrorClear: () => void;
  /** 사람이 카드에서 새로 보내거나 눌렀을 때 부른다. 다시 눌러 달라는 까닭이 새 오류를 가리지 않게 지운다 */
  onActed: (action?: "screen") => void;
  onScreenChange: (open: boolean) => void;
  onDone: (handoff: Handoff, action: HandoffAction) => Promise<FinishEnd>;
}) {
  if (handoff.need === "CONNECTION")
    return (
      <ConnectionCard
        conversationId={conversationId}
        handoff={handoff}
        jump={jump !== null}
        jumpFromNotice={jumpFromNotice}
        error={error}
        onActed={onActed}
        onDone={onDone}
      />
    );
  if (handoff.need === "SIMPLE_AUTH")
    return (
      <SimpleAuthCard
        conversationId={conversationId}
        handoff={handoff}
        jump={jump}
        jumpFromNotice={jumpFromNotice}
        screenOpen={screenOpen}
        error={error}
        onActed={onActed}
        onScreenChange={onScreenChange}
        onDone={onDone}
      />
    );
  return (
    <LoginCard
      conversationId={conversationId}
      handoff={handoff}
      jump={jump}
      jumpFromNotice={jumpFromNotice}
      screenOpen={screenOpen}
      shared={shared}
      error={error}
      errorCode={errorCode}
      onErrorClear={onErrorClear}
      onActed={onActed}
      onScreenChange={onScreenChange}
      onDone={onDone}
    />
  );
}
