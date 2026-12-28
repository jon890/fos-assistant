"use client";

import { useId, useState } from "react";
import { cn } from "cn";
import { Button } from "@/components/ui/button";
import {
  readMemoryChanges,
  type MemoryCapture,
  type MemoryChanges,
} from "@/lib/memory-capture-api";
import {
  memoryChangeBlocks,
  type ChangedSentence,
} from "@/lib/memory-change-diff";

/** 「바뀐 곳 보기」 의 상태다. 펼칠 때마다 다시 읽는다. 그사이 지운 이전 버전을 화면이 계속 보이지 않게 한다. */
export function useCaptureChanges(capture: MemoryCapture) {
  const panelId = useId();
  const [changes, setChanges] = useState<MemoryChanges | null>(null);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);

  return {
    panelId,
    changes,
    loading,
    error,
    async toggle() {
      setError(null);
      if (changes) {
        setChanges(null);
        return;
      }
      setLoading(true);
      const result = await readMemoryChanges(capture.id);
      setLoading(false);
      if (result.ok) setChanges(result.data);
      else setError(result.message);
    },
  };
}

type CaptureChanges = ReturnType<typeof useCaptureChanges>;

export function CaptureChangesButton({ state }: { state: CaptureChanges }) {
  return (
    <Button
      size="xs"
      variant="link"
      data-testid="memory-capture-changes-toggle"
      aria-expanded={state.changes !== null}
      aria-controls={state.changes ? state.panelId : undefined}
      disabled={state.loading}
      onClick={() => void state.toggle()}
    >
      {state.changes ? "접기" : "바뀐 곳 보기"}
    </Button>
  );
}

/** 색만으로 나누지 않도록 뺀 문장에는 취소선을, 두 가지 모두에 읽기 도구용 말을 둔다. */
function Sentence({ sentence }: { sentence: ChangedSentence }) {
  if (sentence.kind === "same") return sentence.text;
  const added = sentence.kind === "added";
  const Tag = added ? "ins" : "del";
  return (
    <>
      <Tag
        data-diff={sentence.kind}
        className={cn(
          "rounded-sm box-decoration-clone px-0.5",
          added
            ? "bg-success-soft text-success no-underline"
            : "bg-destructive-soft text-destructive line-through",
        )}
      >
        <span className="sr-only">{added ? "더함: " : "뺌: "}</span>
        {sentence.text.trimEnd()}
      </Tag>{" "}
    </>
  );
}

function ChangeBlocks({ changes }: { changes: MemoryChanges }) {
  if (!changes.comparable) return <p>이전 내용이 지워져 비교할 수 없어요.</p>;
  const blocks = memoryChangeBlocks(changes.before, changes.after);
  if (blocks.length === 0) return <p>본문에서 바뀐 문장이 없어요.</p>;
  return blocks.map((block, index) =>
    block.kind === "folded" ? (
      <p key={index} className="text-xs">
        {`바뀌지 않은 문단 ${block.count}개`}
      </p>
    ) : (
      <p
        key={index}
        className="whitespace-pre-wrap break-words text-foreground"
      >
        {block.sentences.map((sentence, at) => (
          <Sentence key={at} sentence={sentence} />
        ))}
      </p>
    ),
  );
}

/** 고치기 전과 뒤를 문장 단위로 비교한 자리다. 모델이 쓴 글이라 평문으로만 그린다(ADR-009). */
export function CaptureChangesPanel({ state }: { state: CaptureChanges }) {
  if (state.error)
    return (
      <p role="alert" className="mt-1 text-xs text-destructive">
        {state.error}
      </p>
    );
  if (!state.changes) return null;
  return (
    <section
      id={state.panelId}
      aria-label="바뀐 곳"
      data-testid="memory-capture-changes"
      className="mt-1 flex max-h-96 flex-col gap-1 overflow-y-auto rounded-md border border-border p-2"
    >
      <ChangeBlocks changes={state.changes} />
    </section>
  );
}
