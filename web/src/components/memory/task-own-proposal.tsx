"use client";

import { useState } from "react";
import { Button } from "@/components/ui/button";
import {
  withdrawTaskKnowledgeProposal,
  type TaskKnowledgeOwnProposal,
} from "@/lib/task-knowledge";
import { KnowledgeMarkdown } from "./knowledge-markdown";

/** 내가 낸 검토 전 제안 하나다. 거두면 비서가 더 쓰지 않는다. */
export function TaskOwnProposal({
  proposal,
  refreshing,
  onChange,
}: {
  proposal: TaskKnowledgeOwnProposal;
  refreshing: boolean;
  onChange(): void;
}) {
  const [submitting, setSubmitting] = useState(false);
  const [error, setError] = useState<string>();

  async function withdraw() {
    setSubmitting(true);
    setError(undefined);
    const result = await withdrawTaskKnowledgeProposal(proposal.id);
    setSubmitting(false);
    if (result.ok) onChange();
    else setError(result.message);
  }

  return (
    <div data-testid="own-proposal">
      <p className="mb-1 text-xs text-muted-foreground">
        검토 전 공용 제안
        {proposal.sectionChanged
          ? " · 그사이 공용 절이 바뀌어 비서가 이 제안을 쓰지 않아요"
          : null}
      </p>
      <KnowledgeMarkdown content={proposal.content} />
      <Button
        size="xs"
        variant="outline"
        className="mt-3"
        disabled={submitting || refreshing}
        onClick={() => void withdraw()}
      >
        거두기
      </Button>
      {error ? (
        <p role="alert" className="mt-2 text-xs text-destructive">
          {error}
        </p>
      ) : null}
    </div>
  );
}
