"use client";

import type { ReactNode } from "react";
import { Button } from "@/components/ui/button";
import {
  HANDOFF_RETRY,
  RETRY_EXPIRED,
  RETRY_INVALID,
} from "@/lib/handoff-retry";
import {
  HANDOFF_TEXT,
  handoffActions,
  handoffDoneHint,
  type Handoff,
  type HandoffAction,
  paymentHandoff,
} from "@/lib/handoff";
import { touchTarget } from "./touch-target";
import { ChatCardFrame } from "./chat-card-frame";

/**
 * 화면 넘기기 카드 하나다. 플러그인이 사람이 해야 하는 화면에서 멈추면 생기고, 대화 흐름(그 답 아래, 답이 화면에 없으면 대화 맨 아래)에 그린다.
 *
 * <p>「내 브라우저 열기」 는 남긴 탭의 원격 화면(`screen`)을 이 카드 아래에 펼친다. 좁은 화면은 전체 화면으로 덮는다. 「다 했어요」 와 「그만할래요」 는 그 카드만 닫고 정해 둔 글을 다음
 * 메시지로 보낸다. 결제 카드는 「결제했어요」 와 「사지 않을래요」 둘이다(`handoffActions`).
 * 다른 질문을 보내도 카드는 남는다. 같은 플러그인의 다음 호출이 넘기기 없이 끝나면 서버가 닫는다. 읽기와 상태는 `useConversationHandoffs` 가 갖는다.
 *
 * <p>`retryable` 이면 하위 작업 줄 안의 막힌 주문서 준비 넘기기라 「다시 하기」 를 더한다. 누르면 `onDone` 이 `RETRY` 로 닫는다. 준비 시간이
 * 지나 거절되면 그 자리에 「다시 찾기」(`onSearchAgain`)를 두고, 막힌 준비 넘기기가 아니라고 거절되면 단추를 숨긴다.
 *
 * <p>`onStop` 을 주면 보관함 대화의 카드라 「그만할래요」 만 둔다. 보관함 대화에는 이어 가는 글을 보낼 수 없기 때문이다
 * (single-chat-ui design DECISION9).
 */
export function HandoffCard({
  handoff,
  screen = null,
  onOpen,
  onDone,
  onStop,
  retryable = false,
  onSearchAgain,
  error = null,
}: {
  handoff: Handoff;
  /** 막힌 주문서 준비 넘기기라 「다시 하기」 를 둔다 */
  retryable?: boolean;
  /** 준비 시간이 지나 「다시 하기」 가 거절된 뒤의 「다시 찾기」 다 */
  onSearchAgain?: () => void;
  /** 단추가 거절된 까닭이다. 없으면 null 이다 */
  error?: string | null;
  /** 카드 아래에 펼친 원격 화면이다. 접혀 있으면 null 이다 */
  screen?: ReactNode;
  onOpen?: () => void;
  onDone?: (action: HandoffAction) => void;
  onStop?: () => void;
}) {
  const title = needsVerification(handoff)
    ? "「내 브라우저」에서 추가 인증을 진행해 주세요"
    : uncertainPaymentStage(handoff)
      ? "「내 브라우저」에서 현재 화면을 확인해 주세요"
      : HANDOFF_TEXT[handoff.need].title;
  if (onStop)
    return (
      <ChatCardFrame
        label="화면 넘기기"
        testId="handoff-card"
        title={title}
        status={handoff.connectorTitle}
        actions={
          <Button
            size="sm"
            variant="outline"
            className={touchTarget}
            onClick={onStop}
          >
            그만할래요
          </Button>
        }
      >
        <p className="text-muted-foreground">
          {handoffLead(handoff)} 이어서 하려면 비서에게 다시 맡겨 주세요.
        </p>
      </ChatCardFrame>
    );
  return (
    <>
      <ChatCardFrame
        label="화면 넘기기"
        testId="handoff-card"
        title={title}
        status={handoff.connectorTitle}
        actions={
          <>
            <Button
              size="sm"
              variant="outline"
              className={touchTarget}
              data-handoff-open={handoff.handoffId}
              aria-expanded={screen !== null}
              onClick={() => onOpen?.()}
            >
              내 브라우저 열기
            </Button>
            {handoffActions(handoff.need).map((action) => (
              <Button
                key={action.label}
                size="sm"
                variant={action.outcome === "DONE" ? "default" : "outline"}
                className={touchTarget}
                onClick={() => onDone?.(action)}
              >
                {action.label}
              </Button>
            ))}
            {retryable && error === RETRY_EXPIRED && onSearchAgain ? (
              <Button
                size="sm"
                variant="outline"
                className={touchTarget}
                data-testid="handoff-search-again"
                onClick={onSearchAgain}
              >
                다시 찾기
              </Button>
            ) : retryable &&
              error !== RETRY_EXPIRED &&
              error !== RETRY_INVALID ? (
              <Button
                size="sm"
                variant="outline"
                className={touchTarget}
                data-testid="handoff-retry"
                onClick={() => onDone?.(HANDOFF_RETRY)}
              >
                {HANDOFF_RETRY.label}
              </Button>
            ) : null}
          </>
        }
      >
        <p className="text-muted-foreground">
          {handoffLead(handoff)} {handoffDoneHint(handoff.need)}
        </p>
        {handoff.note ? (
          <p data-testid="handoff-note" className="break-words">
            <span className="text-muted-foreground">
              {paymentHandoff(handoff.need) ? "확인할 것" : "비서의 설명"}:{" "}
            </span>
            {handoff.note}
          </p>
        ) : null}
        {handoff.need === "PAYMENT" &&
        handoff.finalAmountKrw !== null &&
        handoff.expectedTotalKrw !== null ? (
          <dl
            data-testid="handoff-amounts"
            className="grid grid-cols-[auto_1fr] gap-x-3 gap-y-1"
          >
            <dt className="text-muted-foreground">확인한 최종 결제 금액</dt>
            <dd className="font-medium">{won(handoff.finalAmountKrw)}</dd>
            <dt className="text-muted-foreground">승인한 예상 합계</dt>
            <dd>{won(handoff.expectedTotalKrw)}</dd>
          </dl>
        ) : null}
        {error ? (
          <p role="alert" className="text-destructive">
            {error}
          </p>
        ) : null}
      </ChatCardFrame>
      {screen}
    </>
  );
}

/** 승인 카드 없는 결제에서 서버가 인증 단계에만 붙이는 안내다. 주문서도 금액이 비어 있을 수 있다. */
function uncertainPaymentStage(handoff: Handoff): boolean {
  return (
    handoff.need === "PAYMENT" &&
    handoff.finalAmountKrw === null &&
    !needsVerification(handoff)
  );
}

/** 승인 카드 없는 결제에서 서버가 인증 단계에만 붙이는 안내다. */
function needsVerification(handoff: Handoff): boolean {
  return (
    handoff.need === "PAYMENT" &&
    handoff.note === "추가 인증은 직접 진행해 주세요."
  );
}

/** 단계마다 카드 본문의 첫 문장이다. 결제와 탭 확인은 주문서 채우기의 결과 판정이 띄운다. */
function handoffLead(handoff: Handoff): string {
  switch (handoff.need) {
    case "PAYMENT":
      if (needsVerification(handoff))
        return `「${handoff.connectorTitle}」 결제 단추를 누른 뒤 비밀번호나 휴대폰 인증 화면이 떴어요. 인증은 「내 브라우저」에서 직접 해 주세요. 비서는 인증 화면을 조작하지 않아요.`;
      if (uncertainPaymentStage(handoff))
        return `「${handoff.connectorTitle}」 현재 화면을 확인해 주세요. 결제하기 전에 주문서의 내용을 확인해 주세요.`;
      return `「${handoff.connectorTitle}」 주문서까지 채웠고 결제 단추는 누르지 않았어요. 결제는 「내 브라우저」에서 직접 해 주세요.`;
    case "PAYMENT_AUTH":
      return `「${handoff.connectorTitle}」 결제 단추를 누른 뒤 비밀번호나 휴대폰 인증 화면이 떴어요. 인증은 「내 브라우저」에서 직접 해 주세요. 비서는 인증 화면을 조작하지 않아요.`;
    case "TAB_CHECK":
      return `「${handoff.connectorTitle}」 주문서를 채운 결과를 확인하지 못해 다시 보내지 않았어요. 「내 브라우저」에 열린 탭을 확인해 주세요.`;
    case "HUMAN_STEP":
      return "승인하신 조작을 마치고 마지막 단추는 누르지 않았어요. 「내 브라우저」에서 확인한 뒤 직접 눌러 주세요.";
    default:
      return `「${handoff.connectorTitle}」에서 사람이 해야 하는 화면을 만나 멈췄어요. 그 탭을 「내 브라우저」에 열어 두었어요.`;
  }
}

const WON = new Intl.NumberFormat("ko-KR");

function won(value: number): string {
  return `${WON.format(value)}원`;
}
