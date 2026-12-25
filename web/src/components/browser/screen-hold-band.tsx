"use client";

import { useState, type RefObject } from "react";
import { Button } from "@/components/ui/button";
import { describeFailure } from "@/components/error-message";
import {
  finishHandoff,
  giveBackBrowser,
  takeOverBrowser,
} from "@/lib/browser-api";
import { asksTakeOver, type HoldBand } from "@/lib/screen-hold";
import type { ScreenOwnerEvent } from "./use-screen-stream";

const TAKEN: ScreenOwnerEvent = {
  owner: "HUMAN",
  human: "TAKEN",
  work: null,
  more: 0,
};
const NOBODY: ScreenOwnerEvent = {
  owner: "NONE",
  human: null,
  work: null,
  more: 0,
};

/**
 * 얇은 줄의 「직접 할게요」, 「돌려주기」, 「다 했어요」 와 확인 줄의 상태다. 「직접 할게요」 와 「돌려주기」 는 성공하면 다음 사건을 기다리지 않고 띠를 바꾼다.
 * 「다 했어요」 는 남은 부탁 카드가 있을 수 있어 다음 `owner` 사건이 띠를 바꾼다. 확인 띠는 에이전트가 쓰는 중이거나 보기 전용일 때만 켠다.
 */
export function useScreenHold({
  setOwner,
  ownerSeq,
  band,
  conversationId,
  onGivenBack,
  setNotice,
}: {
  setOwner(owner: ScreenOwnerEvent): void;
  /** 받은 `owner` 사건 수. 요청을 보낸 뒤 새 사건이 왔으면 응답으로 띠를 덮지 않는다 */
  ownerSeq: RefObject<number>;
  band: HoldBand | null;
  conversationId: string | null;
  /** 「돌려주기」 가 성공한 뒤 부른다. 대화 화면이 넘기기 목록을 다시 읽는다. */
  onGivenBack?: () => void;
  setNotice(message: string): void;
}) {
  const [asked, setAsked] = useState(false);
  const [busy, setBusy] = useState(false);

  async function call(
    request: () => Promise<Response>,
    failed: string,
    after?: (fresh: boolean) => void,
    overrides: Record<string, string> = {},
  ) {
    setBusy(true);
    const seen = ownerSeq.current;
    try {
      const response = await request();
      if (!response.ok)
        return setNotice(await describeFailure(response, overrides));
      setAsked(false);
      // 요청하는 사이 서버가 더 새로운 주인을 보냈으면(예: 돌려준 뒤 이어 간 일이 바로 쥠) 띠를 덮지 않는다
      after?.(ownerSeq.current === seen);
    } catch {
      setNotice(failed);
    } finally {
      setBusy(false);
    }
  }

  return {
    band,
    confirm: asked && asksTakeOver(band),
    busy,
    // 보기 전용 화면을 누르면 입력은 보내지 않고 「직접 하시겠어요?」 를 묻는다(browser-lock 스펙 REQ1). 승인한 작업 중이면 묻지 않는다
    viewOnlyPress: () => {
      if (asksTakeOver(band)) setAsked(true);
    },
    onDismiss: () => setAsked(false),
    onTakeOver: () =>
      void call(
        () => takeOverBrowser(conversationId),
        "넘겨받지 못했어요. 잠시 뒤 다시 해 주세요.",
        (fresh) => {
          if (fresh) {
            setOwner(TAKEN);
          }
        },
      ),
    onGiveBack: () =>
      void call(
        () => giveBackBrowser(),
        "돌려주지 못했어요. 잠시 뒤 다시 해 주세요.",
        (fresh) => {
          if (fresh) {
            setOwner(NOBODY);
          }
          onGivenBack?.();
        },
      ),
    onFinish: () => {
      const handoffId = band?.handoffId;
      if (handoffId)
        void call(
          () => finishHandoff(handoffId),
          "마치지 못했어요. 잠시 뒤 다시 해 주세요.",
          undefined,
          // 다른 창이나 카드에서 먼저 마친 카드다. 다음 owner 사건이 띠를 바꾼다
          {
            CONVERSATION_NOT_FOUND: "이미 마친 일이에요.",
            // 띠에는 이어서 하기 단추가 없어 대화의 로그인 카드로 안내한다
            BROWSER_LOGIN_NOT_DONE:
              "아직 로그인이 안 됐어요. 남은 단계를 마친 뒤 다시 눌러 주세요.",
            BROWSER_LOGIN_UNCONFIRMED:
              '로그인됐는지 확인하지 못했어요. 로그인을 마쳤다면 대화의 로그인 카드에서 "로그인을 마쳤어요"를 눌러 이어서 할 수 있어요.',
          },
        );
    },
  };
}

export const BAND_TEXT: Record<HoldBand["kind"], string> = {
  agent: "에이전트가 쓰는 중이에요",
  approved: "승인한 작업을 마무리하는 중이에요",
  taken: "직접 하는 중이에요",
  handed: "비서가 부탁한 일을 하는 중이에요",
  idle: "보기 전용이에요",
};

/**
 * 보기 전용 화면을 누르면 얇은 줄 맨 위에 뜨는 「직접 하시겠어요?」 확인 줄이다. 아무도 쓰지 않으면 에이전트가 기다린다고, 에이전트가 쓰는 중이면
 * 돌려줄 때까지 멈춘다고 알린다. 동작은 `docs/features/browser/browser-lock/design.md` 의 「PR2 화면과 API」 가 갖는다.
 */
export function TakeOverConfirm({
  band,
  busy,
  onTakeOver,
  onDismiss,
}: {
  band: HoldBand | null;
  busy: boolean;
  onTakeOver(): void;
  onDismiss(): void;
}) {
  if (band === null) return null;
  return (
    <div
      role="alertdialog"
      aria-label="직접 하시겠어요?"
      data-testid="takeover-confirm"
      className="flex flex-wrap items-center gap-x-2 gap-y-3 rounded-md border border-primary bg-muted px-3 py-2 text-sm"
    >
      <span className="flex-1">
        {band.kind === "idle"
          ? "직접 하시겠어요? 직접 하는 동안 에이전트는 기다려요."
          : "직접 하시겠어요? 에이전트는 돌려줄 때까지 멈춰요."}
      </span>
      <Button size="sm" disabled={busy} onClick={onTakeOver}>
        직접 할게요
      </Button>
      <Button size="sm" variant="outline" onClick={onDismiss}>
        계속 볼게요
      </Button>
    </div>
  );
}
