"use client";

import { useState } from "react";
import { Button } from "@/components/ui/button";
import { Notice } from "@/components/ui/notice";
import { formatWhen } from "@/lib/format";
import {
  ATTENTION_CHANGED_EVENT,
  finishFollowUp,
  keepFollowUpConfirm,
  type FollowUpConfirm,
} from "@/lib/follow-up-api";
import type { MemoryApiResult } from "@/lib/memory-api";

const QUESTION = "이 할 일은 다 하셨나요?";

/** 단추가 없는 상태의 글이다(follow-up-confirm-card design 「카드 상태」). */
const SETTLED: Record<Exclude<FollowUpConfirm["state"], "ASK">, string> = {
  DONE: "다 한 일로 옮겼어요",
  DROPPED: "그만둔 할 일이에요",
  KEPT: "할 일 목록에 그대로 있어요",
  UNDONE: "되돌린 제안이에요",
  MISSING: "지워진 할 일이에요",
};

/**
 * 누른 요청이 실패했지만 카드를 다시 읽으면 실제 상태가 보이는 실패다. 다른 곳에서 먼저 끝냈거나(409) 할 일이 지워졌다(404).
 * 오류 문구 대신 변경 사건을 내 카드를 다시 그린다.
 */
const STALE = new Set(["FOLLOW_UP_STATE_CONFLICT", "FOLLOW_UP_NOT_FOUND"]);

const PRESS_FAILED = "할 일을 바꾸지 못했어요. 다시 눌러 주세요.";

type Action = {
  label: string;
  request: (card: FollowUpConfirm) => Promise<MemoryApiResult<unknown>>;
};

/** 「다 했어요」 는 「할 일」 화면과 같은 끝냄 API 를 부르고(스펙 DECISION10), 「아직이에요」 는 그대로 둠 사건만 남긴다. */
const ACTIONS: Action[] = [
  { label: "다 했어요", request: (card) => finishFollowUp(card.followUpId) },
  {
    label: "아직이에요",
    request: (card) =>
      keepFollowUpConfirm(card.followUpId, card.answerExecutionId),
  },
];

/**
 * 할 일 끝내기 확인 카드다. 바깥 글을 읽은 대화의 끝내기 요청을 사람이 눌러 끝내게 한다(follow-up-confirm-card 스펙 DECISION3).
 *
 * <p>제목과 기한은 저장된 할 일 값이고 평문으로만 그린다(스펙 DECISION5). 단추는 `ASK` 에서만 그리고, 나머지 상태는 글만 남긴다.
 * 누른 뒤에는 성공이든 다시 읽으면 되는 실패든 변경 사건으로 목록을 든 쪽이 다시 읽는다.
 */
export function FollowUpConfirmCard({ card }: { card: FollowUpConfirm }) {
  const [pending, setPending] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);

  async function press({ label, request }: Action) {
    setPending(label);
    setError(null);
    const result = await request(card);
    setPending(null);
    if (result.ok) return;
    if (result.code !== null && STALE.has(result.code))
      window.dispatchEvent(new Event(ATTENTION_CHANGED_EVENT));
    // 서버 문구가 비어도 카드가 실패를 알리게 한다.
    else setError(result.message || PRESS_FAILED);
  }

  return (
    <section
      aria-label={QUESTION}
      data-testid="follow-up-confirm-card"
      data-confirm-state={card.state}
      className="flow-card rounded-lg border border-border bg-card p-3 text-sm"
    >
      <p className="text-xs text-muted-foreground">{QUESTION}</p>
      {card.title !== null ? (
        <p className="mt-1 font-medium break-words whitespace-pre-wrap">
          {card.title}
        </p>
      ) : null}
      {card.dueAt ? (
        <p className="mt-1 text-xs text-muted-foreground">
          기한 {formatWhen(card.dueAt)}
        </p>
      ) : null}
      {card.state === "ASK" ? (
        <div className="mt-2 flex flex-wrap gap-x-2 gap-y-3">
          {ACTIONS.map((action, index) => (
            <Button
              key={action.label}
              size="sm"
              variant={index === 0 ? "default" : "outline"}
              loading={pending === action.label}
              disabled={pending !== null}
              onClick={() => void press(action)}
            >
              {action.label}
            </Button>
          ))}
        </div>
      ) : (
        <p
          data-testid="follow-up-confirm-result"
          className="mt-2 text-xs text-muted-foreground"
        >
          {SETTLED[card.state]}
        </p>
      )}
      {error ? (
        <Notice variant="error" className="mt-2">
          {error}
        </Notice>
      ) : null}
    </section>
  );
}
