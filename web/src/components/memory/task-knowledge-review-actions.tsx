"use client";

import { useState } from "react";
import { Button } from "@/components/ui/button";
import { NativeSelect } from "@/components/ui/native-select";
import { Textarea } from "@/components/ui/textarea";
import type {
  TaskKnowledgeItem,
  TaskKnowledgeReview,
} from "@/lib/task-knowledge";

export function TaskKnowledgeReviewActions({
  source,
  options,
  busy,
  submit,
}: {
  source: TaskKnowledgeItem;
  options: readonly TaskKnowledgeItem[];
  busy: boolean;
  submit(revision: number, review: TaskKnowledgeReview, done: () => void): void;
}) {
  const [merge, setMerge] = useState<{
    source: TaskKnowledgeItem;
    target: TaskKnowledgeItem;
    content: string;
  }>();

  if (merge) {
    return (
      <div className="mt-3 space-y-2">
        <label className="block space-y-1 text-sm">
          <span>합친 본문을 남길 요령</span>
          <NativeSelect
            value={merge.target.id}
            disabled={busy}
            onChange={(event) => {
              const target = options.find(
                (item) => item.id === Number(event.target.value),
              );
              if (target) setMerge(mergeInto(merge.source, target));
            }}
          >
            {options.map((item) => (
              <option value={item.id} key={item.id}>
                {item.title}
              </option>
            ))}
          </NativeSelect>
        </label>
        <Textarea
          aria-label="합쳐서 남길 내용"
          value={merge.content}
          disabled={busy}
          onChange={(event) =>
            setMerge({ ...merge, content: event.target.value })
          }
        />
        {merge.content.length > 2000 ? (
          <p className="text-sm text-destructive">
            합쳐서 남길 내용을 2000자 안으로 줄여 주세요.
          </p>
        ) : null}
        <div className="flex flex-wrap gap-x-2 gap-y-3">
          <Button
            size="xs"
            disabled={
              busy || !merge.content.trim() || merge.content.length > 2000
            }
            onClick={() =>
              submit(
                merge.source.revision,
                {
                  action: "MERGE",
                  targetId: merge.target.id,
                  targetRevision: merge.target.revision,
                  content: merge.content,
                },
                () => setMerge(undefined),
              )
            }
          >
            합치고 이 요령 보관
          </Button>
          <Button
            size="xs"
            variant="outline"
            disabled={busy}
            onClick={() => setMerge(undefined)}
          >
            합치기 취소
          </Button>
        </div>
      </div>
    );
  }

  return (
    <div className="mt-3 flex flex-wrap gap-x-2 gap-y-3" aria-label="요령 정리">
      <Button
        size="xs"
        variant="outline"
        disabled={busy}
        onClick={() => submit(source.revision, { action: "KEEP" }, () => {})}
      >
        그대로 두기
      </Button>
      <Button
        size="xs"
        variant="outline"
        disabled={busy}
        onClick={() => submit(source.revision, { action: "ARCHIVE" }, () => {})}
      >
        보관
      </Button>
      {options.length > 0 ? (
        <Button
          size="xs"
          variant="outline"
          disabled={busy}
          onClick={() => setMerge(mergeInto(source, options[0]))}
        >
          다른 요령과 합치기
        </Button>
      ) : null}
    </div>
  );
}

function mergeInto(source: TaskKnowledgeItem, target: TaskKnowledgeItem) {
  return {
    source,
    target,
    content: `${target.content}\n\n${source.content}`,
  };
}
