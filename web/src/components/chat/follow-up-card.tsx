"use client";

import { useState } from "react";
import { Button } from "@/components/ui/button";
import { Notice } from "@/components/ui/notice";
import { formatWhen } from "@/lib/format";
import {
  acceptFollowUp,
  dropFollowUp,
  finishFollowUp,
  rejectFollowUp,
  type FollowUpView,
} from "@/lib/follow-up-api";
import type { MemoryApiResult } from "@/lib/memory-api";
import { FollowUpDialog } from "./follow-up-dialog";
import { touchTarget } from "./touch-target";

type Change = {
  label: string;
  request: (id: string) => Promise<MemoryApiResult<FollowUpView>>;
};

/** 제안은 받아들이거나 거절하고, 챙기는 할 일은 끝내거나 그만둔다(single-chat-ui design 「할 일과 제안 카드」). */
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
 * 할 일 한 줄의 카드다. 기본 대화의 답 아래와 「할 일」 화면의 챙기는 할 일이 같은 카드를 쓴다.
 *
 * <p>제목은 모델이 쓴 글일 수 있어 평문으로만 그린다(ADR-009). 상태를 바꾸거나 고치면 `follow-up-api` 가 변경 사건을 내고, 목록을
 * 든 쪽이 그 사건으로 다시 읽는다.
 */
export function FollowUpCard({ followUp }: { followUp: FollowUpView }) {
  const [pending, setPending] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [editing, setEditing] = useState(false);
  const changes =
    followUp.status === "PROPOSED" || followUp.status === "OPEN"
      ? CHANGES[followUp.status]
      : [];

  async function change({ label, request }: Change) {
    setPending(label);
    setError(null);
    const result = await request(followUp.id);
    setPending(null);
    if (!result.ok) setError(result.message);
  }

  return (
    <section
      aria-label="할 일"
      data-testid="follow-up-card"
      data-follow-up-status={followUp.status}
      className="rounded-lg border border-border bg-card p-3 text-sm"
    >
      <p className="text-xs text-muted-foreground">
        {followUp.status === "PROPOSED" ? "할 일 제안" : "챙기는 할 일"}
        {followUp.dueAt ? ` · 기한 ${formatWhen(followUp.dueAt)}` : ""}
        {followUp.waiting ? " · 기다리는 중" : ""}
      </p>
      <p className="mt-1 font-medium break-words whitespace-pre-wrap">
        {followUp.title}
      </p>
      <div className="mt-2 flex flex-wrap gap-2">
        {changes.map((item, index) => (
          <Button
            key={item.label}
            size="sm"
            variant={index === 0 ? "default" : "outline"}
            className={touchTarget}
            loading={pending === item.label}
            disabled={pending !== null}
            onClick={() => void change(item)}
          >
            {item.label}
          </Button>
        ))}
        <Button
          size="sm"
          variant="outline"
          className={touchTarget}
          disabled={pending !== null}
          onClick={() => setEditing(true)}
        >
          고치기
        </Button>
      </div>
      {error ? (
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
