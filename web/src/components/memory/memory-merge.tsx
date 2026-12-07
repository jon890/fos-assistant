"use client";

import { useState } from "react";
import { Button } from "@/components/ui/button";
import { Notice } from "@/components/ui/notice";
import { formatFullTime } from "@/lib/format";
import { undoMemoryCapture } from "@/lib/memory-capture-api";
import type { components } from "@/lib/contracts/generated/control-plane";

type Merge = NonNullable<components["schemas"]["MergeView"]>;

/**
 * 되돌릴 수 없을 때의 안내다. 대화에서 합쳤으면 다음 메시지를 보낸 때, 아니면 하루가 지나 옛 문서가 확정된다.
 * 합친 뒤에 고친 문서는 되돌리면 고친 값이 사라지므로 서버가 거절한다.
 */
const MERGE_UNDO_CONFLICT =
  "이제는 되돌릴 수 없어요. 다음 메시지를 보냈거나 하루가 지났거나 합친 뒤에 고쳤어요. 고치기로 바꿔 주세요.";

/** 되돌리기 시간 안의 합친 문서에 보이는 「n개를 합쳤어요 [합치기 되돌리기]」 줄이다. */
export function MemoryMerge({
  merge,
  canUndo,
  onUndone,
}: {
  merge: Merge;
  canUndo: boolean;
  onUndone(): Promise<void>;
}) {
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string>();

  async function undo() {
    if (merge.captureId === undefined) return;
    setBusy(true);
    setError(undefined);
    const result = await undoMemoryCapture(
      merge.captureId,
      MERGE_UNDO_CONFLICT,
    );
    if (!result.ok) {
      setBusy(false);
      setError(result.message);
      return;
    }
    await onUndone();
    setBusy(false);
  }

  return (
    <Notice className="mt-3" data-testid="memory-merge">
      <div className="flex flex-wrap items-center gap-x-3 gap-y-2">
        <span>
          {merge.count ?? 0}개를 합쳤어요
          {merge.undoableUntil ? (
            <span className="text-muted-foreground">
              <span aria-hidden> · </span>
              {formatFullTime(merge.undoableUntil)}까지 되돌릴 수 있어요
            </span>
          ) : null}
        </span>
        {canUndo ? (
          <Button
            size="sm"
            variant="outline"
            loading={busy}
            loadingText="되돌리는 중"
            onClick={() => void undo()}
          >
            합치기 되돌리기
          </Button>
        ) : null}
      </div>
      {error ? (
        <p role="alert" className="mt-2 text-sm text-destructive">
          {error}
        </p>
      ) : null}
    </Notice>
  );
}
