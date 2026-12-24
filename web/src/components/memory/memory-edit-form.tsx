"use client";

import { useState } from "react";
import { Button } from "@/components/ui/button";
import { Label } from "@/components/ui/label";
import { Textarea } from "@/components/ui/textarea";
import { updateMemory } from "@/lib/memory-api";
import type { Memory } from "./memory-list";

const REVISION_CONFLICT = "MEMORY_REVISION_CONFLICT";

async function codeOf(response: Response): Promise<unknown> {
  const payload = (await response.json().catch(() => null)) as {
    code?: unknown;
  } | null;
  return payload?.code;
}

/**
 * 펼친 기억의 본문과 「항상 함께 넣기」 를 고치는 양식이다. 실패하면 닫지 않고 오류를 보인다.
 *
 * <p>보내는 버전 번호는 양식을 연 때의 값이다. 목록이 다시 읽혀도 쓰던 글과 번호가 어긋나지 않는다. 그사이 기억이 바뀌었으면 쓰던 글을
 * 남기고, 취소할 때 `onStale` 로 최신 목록을 읽게 한다.
 */
export function MemoryEditForm({
  memory,
  onCancel,
  onStale,
  onSaved,
}: {
  memory: Memory;
  onCancel(): void;
  onStale(): void;
  onSaved(): Promise<void>;
}) {
  const [revision] = useState(memory.revision);
  const [stale, setStale] = useState(false);
  const [pending, setPending] = useState(false);
  const [error, setError] = useState<string>();

  async function update(event: React.FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const form = new FormData(event.currentTarget);
    setPending(true);
    setError(undefined);
    let response: Response;
    try {
      response = await updateMemory(memory.id, {
        content: form.get("content"),
        alwaysInject: form.get("alwaysInject") === "on",
        expectedRevision: revision,
      });
    } catch {
      setError("기억을 고치지 못했어요.");
      return;
    } finally {
      setPending(false);
    }
    if (!response.ok && (await codeOf(response)) === REVISION_CONFLICT) {
      setStale(true);
      setError(
        "그사이 기억이 바뀌었어요. 쓰던 글을 복사하고 취소를 누르면 최신 내용이 보여요.",
      );
      return;
    }
    if (!response.ok) {
      setError("기억을 고치지 못했어요.");
      return;
    }
    await onSaved();
  }

  return (
    <form onSubmit={(event) => void update(event)}>
      {error ? (
        <p role="alert" className="mb-2 text-sm text-destructive">
          {error}
        </p>
      ) : null}
      <Label htmlFor={`memory-content-${memory.id}`} className="mb-1">
        내용
      </Label>
      {/* Textarea 의 기본 field-sizing-content 는 rows 를 무시하므로 고정으로 되돌린다. */}
      <Textarea
        id={`memory-content-${memory.id}`}
        name="content"
        defaultValue={memory.content}
        required
        rows={4}
        className="field-sizing-fixed"
      />
      <Label className="min-h-11 font-normal">
        <input
          name="alwaysInject"
          type="checkbox"
          defaultChecked={memory.alwaysInject}
          className="accent-primary"
        />
        답을 만들 때 항상 함께 넣기
      </Label>
      <div className="mt-1 flex gap-2">
        <Button
          type="submit"
          size="sm"
          disabled={pending}
          loading={pending}
          loadingText="저장 중"
        >
          저장
        </Button>
        <Button
          type="button"
          size="sm"
          variant="outline"
          onClick={() => {
            onCancel();
            if (stale) onStale();
          }}
        >
          취소
        </Button>
      </div>
    </form>
  );
}
