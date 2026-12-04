"use client";

import { useState } from "react";
import { describeFailure } from "@/components/error-message";
import { Button } from "@/components/ui/button";
import { decideMemoryProposal } from "@/lib/memory-api";
import { ExpandableRow } from "./expandable-row";
import { MemoryMeta } from "./memory-meta";
import type { Memory } from "./memory-list";

/** 에이전트가 제안해 사람의 검토를 기다리는 기억 한 줄이다. 펼쳐 본문을 보고 받아들이거나 거절한다. */
export function MemoryProposal({
  memory,
  targetTitle,
  open,
  readAt,
  onToggle,
  onChanged,
}: {
  memory: Memory;
  targetTitle?: string;
  open: boolean;
  readAt: string;
  onToggle(): void;
  onChanged(): Promise<void>;
}) {
  /** 보내는 중인 결정이다. 누른 단추에만 회전 표시를 두고 다른 단추는 잠그기만 한다. */
  const [pending, setPending] = useState<"accept" | "reject" | null>(null);
  const [error, setError] = useState<string>();
  async function decide(action: "accept" | "reject") {
    setPending(action);
    setError(undefined);
    let response: Response;
    try {
      response = await decideMemoryProposal(memory.id, action);
    } catch {
      setError("제안을 처리하지 못했어요.");
      return;
      setPending(null);
      return;
    }
    try {
      if (!response.ok) {
        setError(await describeFailure(response));
        return;
      }
      await onChanged();
    } finally {
      setPending(null);
    }
  }
  return (
    <ExpandableRow
      title={memory.title}
      meta={<MemoryMeta memory={memory} readAt={readAt} />}
      anchorId={`memory-${memory.id}`}
      open={open}
      onToggle={onToggle}
      tone="review"
    >
      {memory.documentProposal ? (
        <p className="mb-2 break-words text-sm text-muted-foreground">
          {memory.documentProposal === "NEW"
            ? "받아들이면 지식 문서로 남겨요."
            : targetTitle
              ? memory.documentProposal === "ARCHIVE"
                ? `받아들이면 "${targetTitle}" 문서를 보관해요.`
                : `받아들이면 "${targetTitle}" 문서를 대신해요.`
              : "대신할 문서를 찾을 수 없어요. 받아들이면 별도 문서로 남겨요."}
        </p>
      ) : null}
      {memory.unreadable ? (
        <p className="text-sm text-muted-foreground">
          이 기억은 지금 읽지 못해요.
        </p>
      ) : (
        <p className="whitespace-pre-wrap break-words text-sm">
          {memory.content}
        </p>
      )}
      {error ? (
        <p role="alert" className="mt-2 text-sm text-destructive">
          {error}
        </p>
      ) : null}
      <div className="mt-3 flex gap-2">
        <Button
          size="sm"
          disabled={pending !== null}
          loading={pending === "accept"}
          loadingText="받아들이는 중"
          onClick={() => void decide("accept")}
        >
          받아들이기
        </Button>
        <Button
          size="sm"
          variant="outline"
          disabled={pending !== null}
          loading={pending === "reject"}
          loadingText="거절하는 중"
          onClick={() => void decide("reject")}
        >
          거절
        </Button>
      </div>
    </ExpandableRow>
  );
}
