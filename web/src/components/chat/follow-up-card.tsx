"use client";

import { useRouter } from "next/navigation";
import { useState } from "react";
import { Button } from "@/components/ui/button";
import { Notice } from "@/components/ui/notice";
import { describeError } from "@/components/error-message";
import { formatWhen } from "@/lib/format";
import {
  acceptFollowUp,
  dropFollowUp,
  ATTENTION_CHANGED_EVENT,
  finishFollowUp,
  rejectFollowUp,
  resumePaymentFollowUp,
  startFollowUp,
  type FollowUpView,
} from "@/lib/follow-up-api";
import type { MemoryApiResult } from "@/lib/memory-api";
import { useStartedInChat } from "./briefing-resume";
import { FollowUpDialog } from "./follow-up-dialog";

type Change = {
  label: string;
  request: (id: string) => Promise<MemoryApiResult<unknown>>;
  /** 누르는 사이 할 일이 바뀌어 더 할 수 없을 때(409) 공용 문구 대신 보일 글이다. 있으면 할 일을 다시 읽는다 */
  stale?: string;
};

/**
 * 결제 할 일의 「지금 하기」 다. 서버가 결제를 나중에 하기로 내린 할 일에만 `paymentResumable` 을 참으로 준다(payment-handoff 스펙
 * REQ8, DECISION23).
 */
const RESUME: Change = {
  label: "지금 하기",
  request: resumePaymentFollowUp,
  stale: "이미 이어 가고 있거나 끝난 결제예요.",
};

/** 결제 할 일을 「지금 하기」 로 이어 갈 수 없는 까닭의 코드다. 이미 결제됐을 수 있어 할 일은 사람이 닫는다. */
const PAYMENT_BLOCKS = ["PAYMENT_WORK_ENDED", "PAYMENT_WORK_WAITING"];

/** 서버가 단추 대신 보이라고 한 까닭이다. 이어 갈 수 있거나 결제 할 일이 아니면 없다. */
function paymentBlock(followUp: FollowUpView): string | null {
  if (followUp.paymentWorkEnded) return describeError("PAYMENT_WORK_ENDED", "");
  if (followUp.paymentWorkWaiting)
    return describeError("PAYMENT_WORK_WAITING", "");
  return null;
}

/** 비서가 스스로 낸 제안을 거절한다. 같은 제안을 다시 내지 않는 규칙은 서버가 갖는다. */
const DISMISS: Change = { label: "필요 없어요", request: rejectFollowUp };

/**
 * 챙기는 할 일은 끝내거나 그만둔다. 여기의 제안은 사용자가 적어 달라고 했지만 바로 적지 못한 할 일이라 받아들이거나 거절한다. 비서가 스스로 낸
 * 제안은 이 단추를 쓰지 않는다(attention 스펙 「비서의 제안을 바로 진행하기」).
 */
const CHANGES: Record<"PROPOSED" | "OPEN", Change[]> = {
  PROPOSED: [
    { label: "받아들이기", request: acceptFollowUp },
    { label: "거절", request: rejectFollowUp },
  ],
  OPEN: [
    { label: "끝냄", request: finishFollowUp },
    { label: "그만둠", request: dropFollowUp },
  ],
};

/**
 * 지금 바로 하는 단추다. 결제 할 일은 결제를 이어 가고, 시작 글이 있는 할 일은 그 글을 기본 대화에 보낸다. 서버가 둘을 함께 주지 않지만, 함께
 * 와도 결제 하나만 보인다(card-statement 설계 「할 일에서 시작하기」).
 */
function nowChange(followUp: FollowUpView, start: Change): Change | undefined {
  if (followUp.status !== "OPEN") return undefined;
  if (followUp.paymentResumable) return RESUME;
  return followUp.startText ? start : undefined;
}

/** 카드의 머리다. 비서가 스스로 낸 제안이면 어디서 봤는지를 함께 보인다. */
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

/**
 * 할 일 한 줄의 카드다. 기본 대화의 답 아래와 「할 일」 화면의 챙기는 할 일이 같은 카드를 쓴다.
 *
 * <p>제목은 모델이 쓴 글일 수 있어 평문으로만 그린다(ADR-009). 상태를 바꾸거나 고치면 `follow-up-api` 가 변경 사건을 내고, 목록을
 * 든 쪽이 그 사건으로 다시 읽는다. 시작 글은 사용자 이름으로 보낼 글이라 줄이거나 접지 않고 평문으로 모두 보인다.
 */
export function FollowUpCard({ followUp }: { followUp: FollowUpView }) {
  const router = useRouter();
  const startedInChat = useStartedInChat();
  const [pending, setPending] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [editing, setEditing] = useState(false);
  /**
   * 「지금 하기」 가 성공했을 때 보던 할 일이다. 다시 읽은 할 일이 올 때까지 단추를 막아, 그 사이 다시 눌러 409 안내가 잠깐 보이지 않게
   * 한다. 다시 읽으면 목록이 새 값을 주므로 그때 푼다.
   */
  const [settling, setSettling] = useState<FollowUpView | null>(null);
  if (settling !== null && settling !== followUp) setSettling(null);
  /** 이어 갈 수 없다고 거절됐을 때 보던 할 일이다. 다시 읽으면 까닭은 서버가 준 값으로 보이므로 그때의 오류 글을 지운다. */
  const [refused, setRefused] = useState<FollowUpView | null>(null);
  if (refused !== null && refused !== followUp) {
    setRefused(null);
    setError(null);
  }
  const busy = pending !== null || settling !== null;
  const changes =
    followUp.status === "PROPOSED" || followUp.status === "OPEN"
      ? CHANGES[followUp.status]
      : [];
  const proposal = followUp.status === "PROPOSED" ? followUp.proposal : null;
  const start: Change = {
    label: proposal ? "지금 바로 진행하기" : "지금 하기",
    request: startAndOpen,
    stale: proposal
      ? "이미 처리했거나 기한이 지난 제안이에요."
      : "지금은 시작할 수 없는 할 일이에요.",
  };
  // 「지금 하기」 는 끝냄 앞에 둔다(payment-handoff 설계 「화면(PR3)」)
  const now = proposal ? start : nowChange(followUp, start);
  const rest = proposal ? [DISMISS] : changes;
  const shown = now ? [now, ...rest] : rest;
  const blocked = paymentBlock(followUp);

  /** 시작했거나 이미 시작했으면 그 대화로 간다. 그 대화를 보는 중이면 옮기지 않고 대기 말풍선과 답을 받는다. */
  async function startAndOpen(id: string) {
    const result = await startFollowUp(id, proposal !== null);
    if (result.ok && !(await startedInChat(result.data.conversationId)))
      router.push(`/chat/${result.data.conversationId}`);
    return result;
  }

  async function change(item: Change) {
    setPending(item.label);
    setError(null);
    const result = await item.request(followUp.id);
    if (result.ok && (item === RESUME || proposal)) setSettling(followUp);
    // 제안은 시작하면 챙기는 할 일이 된다. 목록을 든 쪽이 다시 읽게 한다
    if (result.ok && proposal && item === start)
      window.dispatchEvent(new Event(ATTENTION_CHANGED_EVENT));
    setPending(null);
    if (result.ok) return;
    if (result.code && PAYMENT_BLOCKS.includes(result.code)) {
      // 다시 읽으면 단추가 빠지고 같은 까닭이 카드에 남는다
      window.dispatchEvent(new Event(ATTENTION_CHANGED_EVENT));
      setRefused(followUp);
      setError(describeError(result.code, ""));
    } else if (item.stale && result.code === "FOLLOW_UP_STATE_CONFLICT") {
      // 더 이어 가거나 시작할 상태가 아니다. 다시 읽으면 단추가 빠진다
      window.dispatchEvent(new Event(ATTENTION_CHANGED_EVENT));
      setError(item.stale);
    } else if (item.stale && result.code === "FOLLOW_UP_NOT_FOUND") {
      // 할 일이 지워졌다. 다시 읽으면 카드가 빠진다
      window.dispatchEvent(new Event(ATTENTION_CHANGED_EVENT));
    } else setError(result.message);
  }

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
      {now === start ? (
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
            「{start.label}」 를 누르면 이 글을 보내요
          </p>
          <p
            data-testid="follow-up-start-text"
            className="mt-1 break-words whitespace-pre-wrap"
          >
            {followUp.startText}
          </p>
        </div>
      ) : null}
      {blocked ? (
        <p
          data-testid="follow-up-payment-blocked"
          className="mt-1 break-words text-muted-foreground"
        >
          {blocked}
        </p>
      ) : null}
      <div className="mt-2 flex flex-wrap gap-x-2 gap-y-3">
        {shown.map((item, index) => (
          <Button
            key={item.label}
            size="sm"
            variant={index === 0 ? "default" : "outline"}
            loading={
              pending === item.label || (settling !== null && item === RESUME)
            }
            disabled={busy}
            onClick={() => void change(item)}
          >
            {item.label}
          </Button>
        ))}
        {proposal ? null : (
          <Button
            size="sm"
            variant="outline"
            disabled={busy}
            onClick={() => setEditing(true)}
          >
            고치기
          </Button>
        )}
      </div>
      {error && error !== blocked ? (
        <Notice variant="error" className="mt-2">
          {error}
        </Notice>
      ) : null}
      <FollowUpDialog
        open={editing}
        onOpenChange={setEditing}
        followUp={{
          id: followUp.id,
          title: followUp.title,
          dueAt: followUp.dueAt,
          waiting: followUp.waiting,
        }}
        onSaved={() => setEditing(false)}
      />
    </section>
  );
}
