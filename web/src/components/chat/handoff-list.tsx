"use client";

import { Button } from "@/components/ui/button";
import {
  HANDOFF_TEXT,
  handoffActions,
  handoffDoneHint,
  type Handoff,
  type HandoffAction,
} from "@/lib/handoff";
import { touchTarget } from "./touch-target";
import { ChatCardFrame } from "./chat-card-frame";

/**
 * 옆 패널의 「할 일」 탭에 그 대화의 화면 넘기기 카드를 보인다. 플러그인이 사람이 해야 하는 화면에서 멈추면 생긴다.
 *
 * <p>「내 브라우저 열기」 는 남긴 탭을 같은 패널의 「내 브라우저」 탭에 띄운다. 「다 했어요」 와 「그만할래요」 는 그 카드만 닫고 정해 둔 글을 다음
 * 메시지로 보낸다. 결제 카드는 「결제했어요」 와 「사지 않을래요」 둘이다(`handoffActions`).
 * 다른 질문을 보내도 카드는 남는다. 같은 플러그인의 다음 호출이 넘기기 없이 끝나면 서버가 닫는다. 읽기와 상태는 `useConversationHandoffs` 가 갖는다.
 */
export function HandoffList({
  handoffs,
  onOpen,
  onDone,
}: {
  handoffs: Handoff[];
  onOpen: (handoff: Handoff) => void;
  onDone: (handoff: Handoff, action: HandoffAction) => void;
}) {
  if (handoffs.length === 0) return null;
  return (
    <div className="flex flex-col gap-2">
      {handoffs.map((handoff) => (
        <HandoffCard
          key={handoff.handoffId}
          handoff={handoff}
          onOpen={() => onOpen(handoff)}
          onDone={(action) => onDone(handoff, action)}
        />
      ))}
    </div>
  );
}

/**
 * 넘기기 카드 하나다. `onStop` 을 주면 보관함 대화의 카드라 「그만할래요」 만 둔다. 보관함 대화에는 이어 가는 글을 보낼 수 없기 때문이다
 * (single-chat-ui design DECISION9).
 */
export function HandoffCard({
  handoff,
  onOpen,
  onDone,
  onStop,
}: {
  handoff: Handoff;
  onOpen?: () => void;
  onDone?: (action: HandoffAction) => void;
  onStop?: () => void;
}) {
  const text = HANDOFF_TEXT[handoff.need];
  if (onStop)
    return (
      <ChatCardFrame
        label="화면 넘기기"
        testId="handoff-card"
        title={text.title}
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
    <ChatCardFrame
      label="화면 넘기기"
      testId="handoff-card"
      title={text.title}
      status={handoff.connectorTitle}
      actions={
        <>
          <Button
            size="sm"
            variant="outline"
            className={touchTarget}
            data-handoff-open={handoff.handoffId}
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
        </>
      }
    >
      <p className="text-muted-foreground">
        {handoffLead(handoff)} {handoffDoneHint(handoff.need)}
      </p>
      {handoff.note ? (
        <p data-testid="handoff-note" className="break-words">
          <span className="text-muted-foreground">
            {handoff.need === "PAYMENT" ? "확인할 것" : "비서의 설명"}:{" "}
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
    </ChatCardFrame>
  );
}

/** 단계마다 카드 본문의 첫 문장이다. 결제와 탭 확인은 주문서 채우기의 결과 판정이 띄운다. */
function handoffLead(handoff: Handoff): string {
  switch (handoff.need) {
    case "PAYMENT":
      return `「${handoff.connectorTitle}」 주문서까지 채웠고 결제 단추는 누르지 않았어요. 결제는 「내 브라우저」에서 직접 해 주세요.`;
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
