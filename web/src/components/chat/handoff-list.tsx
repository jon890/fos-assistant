"use client";

import type { ReactNode } from "react";
import { Button } from "@/components/ui/button";
import { handoffSiteName } from "@/lib/handoff-stage";
import {
  HANDOFF_RETRY,
  RETRY_EXPIRED,
  RETRY_INVALID,
} from "@/lib/handoff-retry";
import {
  HANDOFF_TEXT,
  opensScreen,
  USER_ASKED_NOTE,
  handoffActions,
  handoffDoneHint,
  type Handoff,
  type HandoffAction,
  paymentHandoff,
} from "@/lib/handoff";
import { ChatCardFrame } from "./chat-card-frame";

/**
 * 화면 넘기기 카드 하나다. 플러그인이 사람이 해야 하는 화면에서 멈추면 생기고, 대화 흐름(그 답 아래, 답이 화면에 없으면 대화 맨 아래)에 그린다.
 *
 * <p>「화면 열기」 는 남긴 탭의 원격 화면(`screen`)을 이 카드 아래에 펼친다. 좁은 화면은 전체 화면으로 덮는다. 「다 했어요」 와 「그만할래요」 는 그 카드만 닫고 정해 둔 글을 다음
 * 메시지로 보낸다. 결제 카드는 「결제했어요」 와 「사지 않을래요」 둘이고, 결제를 이미 보냈으면 「인증을 마쳤어요」 와 「인증하지 않을래요」 다(`handoffActions`).
 * 다른 질문을 보내도 카드는 남는다. 같은 플러그인의 다음 호출이 넘기기 없이 끝나면 서버가 닫는다. 읽기와 상태는 `useConversationHandoffs` 가 갖는다.
 *
 * <p>`retryable` 이면 하위 작업 줄 안의 막힌 주문서 준비 넘기기라 「다시 하기」 를 더한다. 누르면 `onDone` 이 `RETRY` 로 닫는다. 준비 시간이
 * 지나 거절되면 그 자리에 「다시 찾기」(`onSearchAgain`)를 두고, 막힌 준비 넘기기가 아니라고 거절되면 단추를 숨긴다.
 *
 * <p>글을 쓸 수 없는 보관함과 살펴보기 대화의 카드도 같은 단추를 쓴다. 「다 했어요」 뒤의 일은 서버가 그 대화에서 이어 간다
 * (single-chat-ui design DECISION9). 단추가 거절되면 카드가 남고 까닭(`error`)을 보인다.
 */
export function HandoffCard({
  handoff,
  screen = null,
  onOpen,
  onDone,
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
}) {
  // 비서가 결제를 보낸 화면이 먼저다. 승인 카드 없는 결제의 인증 단계와 금액을 모르는 주문서도 무엇이 떴는지를 제목으로 쓴다
  const title = handoff.paymentSent
    ? "결제를 보냈어요"
    : needsVerification(handoff)
      ? HANDOFF_TEXT.PAYMENT_AUTH.title
      : uncertainPaymentStage(handoff)
        ? "결제 전 화면이에요"
        : HANDOFF_TEXT[handoff.need].title;
  return (
    <>
      <ChatCardFrame
        label="화면 넘기기"
        testId="handoff-card"
        handoffId={handoff.handoffId}
        title={handoffTitle(handoff, title)}
        status={handoffSiteName(handoff) ?? "브라우저 화면"}
        actions={
          <>
            {opensScreen(handoff.need) ? (
              <Button
                size="sm"
                variant="outline"
                data-handoff-open={handoff.handoffId}
                aria-expanded={screen !== null}
                onClick={() => onOpen?.()}
              >
                화면 열기
              </Button>
            ) : null}
            {handoffActions(handoff.need, handoff.paymentSent).map((action) => (
              <Button
                key={action.label}
                size="sm"
                variant={action.outcome === "DONE" ? "default" : "outline"}
                onClick={() => onDone?.(action)}
              >
                {action.label}
              </Button>
            ))}
            {retryable && error === RETRY_EXPIRED && onSearchAgain ? (
              <Button
                size="sm"
                variant="outline"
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
          {handoffLead(handoff)}{" "}
          {handoffDoneHint(handoff.need, handoff.paymentSent)}
        </p>
        {handoff.showtime ? (
          <p data-testid="handoff-showtime" className="break-words">
            <span className="text-muted-foreground">고른 회차: </span>
            {handoff.showtime}
          </p>
        ) : null}
        {handoff.authUnconfirmed ? (
          <p data-testid="handoff-check-phone" className="break-words">
            앞서 보낸 인증 요청이 갔는지 확인하지 못했어요. 휴대폰에 인증 요청이
            왔는지 먼저 확인해 주세요. 왔으면 화면에서 다시 누르지 말고
            휴대폰에서 이어 가 주세요.
          </p>
        ) : null}
        {handoff.note && handoff.note !== USER_ASKED_NOTE ? (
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

/**
 * 카드 제목이다. 무엇이 떴는지를 말하고, 서버가 정한 사이트 이름을 알면 앞에 붙인다(사용자 결정 2026-12-16). 예: "무신사 화면에 사람 확인이 떴어요".
 * 제목만으로 할 일을 말하는 사람 몫 단계와 직접 쓰기는 이름을 붙이지 않는다.
 */
function handoffTitle(handoff: Handoff, title: string): string {
  const site = handoffSiteName(handoff);
  if (
    !site ||
    handoff.need === "HUMAN_STEP" ||
    handoff.need === "HUMAN_BROWSER"
  )
    return title;
  if (
    handoff.need === "BOT_CHECK" ||
    handoff.need === "CAPTCHA" ||
    handoff.need === "DEVICE_CHECK"
  )
    return `${site} 화면에 ${title}`;
  return `${site} ${title}`;
}

/**
 * 단계마다 카드 본문의 첫 문장이다. 제목이 말한 화면에서 무엇을 하면 되는지를 말하고, 할 일은 "화면 열기" 로 시작한다(사용자 결정 2026-12-16).
 * 결제와 탭 확인은 주문서 채우기의 결과 판정이 띄운다.
 */
function handoffLead(handoff: Handoff): string {
  switch (handoff.need) {
    case "LOGIN":
      return "화면을 열어 로그인해 주세요.";
    case "BOT_CHECK":
      return "로봇이 아닌지 묻는 확인이에요. 화면을 열어 확인 칸을 눌러 주세요.";
    case "CAPTCHA":
      return "화면을 열어 그림에 보이는 글자를 넣어 주세요.";
    case "DEVICE_CHECK":
      return "화면을 열어 인증을 마쳐 주세요. 휴대폰 간편인증 화면이면 비서가 따로 묻는 카드로 받아요.";
    case "UNEXPECTED_PAGE":
      return handoff.note === USER_ASKED_NOTE
        ? USER_ASKED_NOTE
        : (handoff.guide ??
            "비서가 이 화면에서 더 진행하지 못했어요. 화면을 열어 비서의 설명을 보고 필요한 것을 해 주세요.");
    case "HUMAN_BROWSER":
      return "먼저 뜬 카드에서 부탁한 일을 해 주세요.";
    // 사람이 직접 결제하는 지금 동작의 문구다. 신규 접수 전환(PR4) 뒤에는 비서가 결제 단추까지 누르고 결제 카드 대신 결제 인증 카드만 쓴다(사용자 결정 2026-12-16)
    case "PAYMENT":
      if (handoff.paymentSent)
        return "결제 요청은 이미 보냈어요. 화면을 열어 인증 같은 남은 단계를 마쳐 주세요. 다시 결제하지 마세요.";
      if (needsVerification(handoff))
        return "화면을 열어 비밀번호나 휴대폰 인증을 직접 해 주세요. 비서는 인증 화면을 조작하지 않아요.";
      if (uncertainPaymentStage(handoff))
        return "결제하기 전에 화면을 열어 주문서의 내용을 확인해 주세요.";
      return "주문서까지 채웠고 결제 단추는 누르지 않았어요. 화면을 열어 금액을 확인하고 직접 결제해 주세요.";
    case "PAYMENT_AUTH":
      return "화면을 열어 비밀번호나 휴대폰 인증을 직접 해 주세요. 비서는 인증 화면을 조작하지 않아요.";
    case "TAB_CHECK":
      return "다시 보내지 않았어요. 화면을 열어 열린 탭을 확인해 주세요.";
    case "HUMAN_STEP":
      return "승인하신 조작은 마쳤어요. 화면을 열어 확인한 뒤 마지막 단추를 직접 눌러 주세요.";
    default: {
      const site = handoffSiteName(handoff);
      return `${site ? `「${site}」에서` : "이 화면에서"} 사람이 해야 하는 화면을 만나 멈췄어요. 화면을 열어 마쳐 주세요.`;
    }
  }
}

const WON = new Intl.NumberFormat("ko-KR");

function won(value: number): string {
  return `${WON.format(value)}원`;
}
