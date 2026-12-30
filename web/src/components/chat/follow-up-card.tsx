"use client";

import Link from "next/link";
import { useId, useRef, useState, type FormEvent } from "react";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Notice } from "@/components/ui/notice";
import { describeError } from "@/components/error-message";
import { formatWhen } from "@/lib/format";
import {
  acceptFollowUp,
  ATTENTION_CHANGED_EVENT,
  dropFollowUp,
  redirectFollowUp,
  resumePaymentFollowUp,
  startFollowUp,
  type FollowUpStart,
  type FollowUpView,
} from "@/lib/follow-up-api";
import type { MemoryApiResult } from "@/lib/memory-api";
import { useStartedInChat } from "./briefing-resume";
import { useUnsentFollowUpDirection } from "./follow-up-redirect-notices";

const PAYMENT_BLOCKS = ["PAYMENT_WORK_ENDED", "PAYMENT_WORK_WAITING"];
type Action = "start" | "redirect" | "resume" | "accept" | "drop";
type ActionResult = MemoryApiResult<FollowUpStart | FollowUpView | null>;
type ActionError = { message: string; untilRead?: boolean };

function errorOf(
  action: Action,
  result: Extract<ActionResult, { ok: false }>,
): ActionError {
  if (result.code && PAYMENT_BLOCKS.includes(result.code)) {
    return { message: describeError(result.code, ""), untilRead: true };
  }
  if (result.code === "FOLLOW_UP_STATE_CONFLICT") {
    if (action === "resume")
      return { message: "이미 이어 가고 있거나 끝난 결제예요." };
    if (action === "start")
      return { message: "지금은 시작할 수 없는 할 일이에요." };
  }
  return { message: result.message };
}

/** 서버가 단추 대신 보이라고 한 까닭이다. 이어 갈 수 있거나 결제 할 일이 아니면 없다. */
function paymentBlock(followUp: FollowUpView): string | null {
  if (followUp.paymentWorkEnded) return describeError("PAYMENT_WORK_ENDED", "");
  if (followUp.paymentWorkWaiting)
    return describeError("PAYMENT_WORK_WAITING", "");
  return null;
}

function headOf(followUp: FollowUpView): string {
  const kind = followUp.status === "PROPOSED" ? "할 일 제안" : "챙기는 할 일";
  const head =
    followUp.status === "PROPOSED" && followUp.proposal
      ? `이어서 할 일 · ${followUp.proposal.source}에서 봤어요`
      : kind;
  return [
    head,
    followUp.dueAt ? `기한 ${formatWhen(followUp.dueAt)}` : "",
    followUp.waiting ? "기다리는 중" : "",
  ]
    .filter(Boolean)
    .join(" · ");
}

/** 보드와 기본 대화가 함께 쓰는 카드다. 대화로 보낼 글은 평문으로 모두 보인다. */
export function FollowUpCard({ followUp }: { followUp: FollowUpView }) {
  const proposed = followUp.status === "PROPOSED";
  const proposal = proposed ? followUp.proposal : null;
  return (
    <section
      aria-label="할 일"
      data-testid="follow-up-card"
      data-follow-up-status={followUp.status}
      className="flow-card rounded-lg border border-border bg-card p-3 text-sm"
    >
      <p className="text-xs text-muted-foreground">{headOf(followUp)}</p>
      <p className="mt-1 font-medium break-words whitespace-pre-wrap">
        {followUp.title}
      </p>
      {proposal ? (
        <p
          data-testid="follow-up-reason"
          className="mt-1 break-words whitespace-pre-wrap"
        >
          {proposal.reason}
        </p>
      ) : null}
      {followUp.startText ? (
        <div className="mt-2 rounded-md bg-muted px-3 py-2">
          {proposal ? (
            <p
              data-testid="follow-up-offer"
              className="mb-2 font-medium break-words whitespace-pre-wrap"
            >
              {proposal.offer}
            </p>
          ) : null}
          <p className="text-xs text-muted-foreground">
            「지금 하기」 를 누르면 이 글을 보내요
          </p>
          <p
            data-testid="follow-up-start-text"
            className="mt-1 break-words whitespace-pre-wrap"
          >
            {followUp.startText}
          </p>
        </div>
      ) : null}
      {proposed || followUp.status === "OPEN" ? (
        <FollowUpChoices followUp={followUp} />
      ) : null}
    </section>
  );
}

/** 단추의 응답을 먼저 보이고, 다음 목록을 받으면 서버가 준 값으로 돌아간다. */
function FollowUpChoices({ followUp }: { followUp: FollowUpView }) {
  const { id, status, proposal, startText, paymentResumable } = followUp;
  const proposed = status === "PROPOSED";
  const acceptOnly = proposed && !proposal;
  const startedInChat = useStartedInChat();
  const directionId = useId();
  const pressing = useRef(false);
  const unsent = useUnsentFollowUpDirection(id);
  const [pending, setPending] = useState<Action | null>(null);
  const [settling, setSettling] = useState(false);
  // 결제를 이어 가는 응답에는 본문이 없다. 다음 목록에서 대화 식별자를 받는다.
  const [started, setStarted] = useState<string | true | null>(null);
  const [error, setError] = useState<ActionError | null>(null);
  const [shown, setShown] = useState(followUp);
  if (shown !== followUp) {
    setShown(followUp);
    setSettling(false);
    setStarted(null);
    if (error?.untilRead) setError(null);
  }
  const [directionOpen, setDirectionOpen] = useState(false);
  const [droppedRunning, setDroppedRunning] = useState(false);

  const running = followUp.runningConversationId ?? started;
  const blocked = running ? null : paymentBlock(followUp);
  const busy = pending !== null || settling;
  const canStart = Boolean(startText) || paymentResumable;

  async function press(
    action: Action,
    request: () => Promise<ActionResult>,
    direction?: string,
  ) {
    if (pressing.current) return;
    pressing.current = true;
    setPending(action);
    setError(null);
    try {
      const result = await request();
      if (result.ok) {
        if (result.data && "outcome" in result.data) {
          setStarted(result.data.conversationId);
          void startedInChat(result.data.conversationId);
          if (result.data.outcome === "STARTED") unsent.setText(null);
          else if (direction !== undefined) unsent.setText(direction);
        } else {
          setSettling(true);
          if (action === "resume") {
            setStarted(true);
            unsent.setText(null);
          }
        }
        if (action === "redirect") setDirectionOpen(false);
        if (action === "drop" && running) setDroppedRunning(true);
      } else {
        setError(errorOf(action, result));
      }
      if (
        result.ok ||
        result.code === "FOLLOW_UP_STATE_CONFLICT" ||
        result.code === "FOLLOW_UP_NOT_FOUND" ||
        (result.code && PAYMENT_BLOCKS.includes(result.code))
      ) {
        window.dispatchEvent(new Event(ATTENTION_CHANGED_EVENT));
      }
    } finally {
      pressing.current = false;
      setPending(null);
    }
  }

  return (
    <>
      {running ? <RunningStatus conversation={running} /> : null}
      {droppedRunning ? (
        <Notice variant="warning" role="alert" className="mt-2">
          이미 시작한 일은 계속돼요. 대화에서 진행을 볼 수 있어요.
        </Notice>
      ) : null}
      {unsent.text ? (
        <UnsentDirection
          text={unsent.text}
          onDismiss={() => unsent.setText(null)}
        />
      ) : null}
      {blocked ? (
        <p
          data-testid="follow-up-payment-blocked"
          className="mt-1 break-words text-muted-foreground"
        >
          {blocked}
        </p>
      ) : null}
      <div className="mt-2 flex gap-1.5">
        {acceptOnly ? (
          <Button
            size="xs"
            loading={pending === "accept"}
            disabled={busy}
            onClick={() => void press("accept", () => acceptFollowUp(id))}
          >
            받아들이기
          </Button>
        ) : null}
        {canStart && !acceptOnly ? (
          <Button
            size="xs"
            loading={pending === "start" || pending === "resume"}
            disabled={busy || Boolean(running)}
            onClick={() =>
              paymentResumable
                ? void press("resume", () => resumePaymentFollowUp(id))
                : void press("start", () => startFollowUp(id, proposed))
            }
          >
            지금 하기
          </Button>
        ) : null}
        {!acceptOnly ? (
          <Button
            size="xs"
            variant="outline"
            aria-expanded={directionOpen && !running}
            aria-controls={directionOpen && !running ? directionId : undefined}
            disabled={busy || Boolean(running)}
            onClick={() => setDirectionOpen((open) => !open)}
          >
            다르게 하기
          </Button>
        ) : null}
        <Button
          size="xs"
          variant="outline"
          loading={pending === "drop"}
          disabled={busy}
          onClick={() => void press("drop", () => dropFollowUp(id))}
        >
          하지 않기
        </Button>
      </div>
      {directionOpen && !running ? (
        <FollowUpDirection
          id={directionId}
          disabled={busy}
          sending={pending === "redirect"}
          onSend={(text) =>
            void press(
              "redirect",
              () => redirectFollowUp(id, proposed, text),
              text,
            )
          }
        />
      ) : null}
      {error && error.message !== blocked ? (
        <Notice variant="error" className="mt-2">
          {error.message}
        </Notice>
      ) : null}
    </>
  );
}

function UnsentDirection({
  text,
  onDismiss,
}: {
  text: string;
  onDismiss(): void;
}) {
  return (
    <Notice variant="warning" role="alert" className="mt-2">
      <p>
        이미 진행 중이에요. 적은 글이 전해졌는지 대화에서 확인해 주세요.
      </p>
      <p className="mt-1 break-words whitespace-pre-wrap">{text}</p>
      <Button size="xs" variant="outline" className="mt-2" onClick={onDismiss}>
        안내 닫기
      </Button>
    </Notice>
  );
}

function RunningStatus({ conversation }: { conversation: string | true }) {
  return (
    <div className="mt-2 flex items-center gap-2 text-xs" role="status">
      <span className="font-medium">진행 중</span>
      {typeof conversation === "string" ? (
        <Link
          href={`/chat/${conversation}`}
          prefetch={false}
          className="text-primary underline underline-offset-2"
        >
          대화에서 보기
        </Link>
      ) : null}
    </div>
  );
}

function FollowUpDirection({
  id,
  disabled,
  sending,
  onSend,
}: {
  id: string;
  disabled: boolean;
  sending: boolean;
  onSend(text: string): void;
}) {
  const [direction, setDirection] = useState("");

  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const text = direction.trim();
    if (!disabled && text) onSend(text);
  }

  return (
    <form id={id} onSubmit={submit} className="mt-2 flex items-center gap-2">
      <Input
        aria-label="다르게 할 내용"
        placeholder="메일 말고 문자를 확인해 줘"
        value={direction}
        maxLength={500}
        disabled={disabled}
        onChange={(event) => setDirection(event.target.value)}
      />
      <Button
        type="submit"
        size="sm"
        loading={sending}
        disabled={disabled || direction.trim() === ""}
      >
        보내기
      </Button>
    </form>
  );
}
