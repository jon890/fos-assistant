"use client";

import { useState, type ReactNode } from "react";
import { describeAdminError } from "@fos/shared/components/error-message.ts";
import { Button } from "@fos/shared/components/ui/button.tsx";
import { Notice } from "@fos/shared/components/ui/notice.tsx";
import { formatWhen } from "@fos/shared/lib/format.ts";
import {
  cacheLabel,
  refreshServerValues,
  type CacheRefresh,
} from "../../lib/cache-refresh-api.ts";

type Outcome =
  | { kind: "done"; at: string }
  | { kind: "kept"; names: readonly string[] }
  | { kind: "failed"; text: string }
  | null;

async function reread(): Promise<Outcome> {
  try {
    const response = await refreshServerValues();
    if (!response.ok) {
      const payload = (await response.json().catch(() => ({}))) as {
        code?: string;
        message?: string;
      };
      return {
        kind: "failed",
        text: describeAdminError(
          payload.code ?? "INTERNAL_ERROR",
          payload.message ?? "요청을 처리하지 못했어요.",
        ),
      };
    }
    const { caches, kept } = (await response.json()) as CacheRefresh;
    if (kept.length > 0) return { kind: "kept", names: kept };
    // 모두 다시 읽었으면 어느 항목의 시각이든 이번에 읽은 때다.
    return {
      kind: "done",
      at: caches[0]?.refreshedAt ?? new Date().toISOString(),
    };
  } catch {
    return {
      kind: "failed",
      text: "요청을 보내지 못했어요. 잠시 뒤 다시 해 주세요.",
    };
  }
}

/**
 * 서버가 설정과 글을 모두 다시 읽게 하는 단추와 그 설명, 결과다. `children` 은 단추 옆에 함께 두는 화면의 단추다.
 */
export function ServerReread({ children }: { children?: ReactNode }) {
  const [busy, setBusy] = useState(false);
  const [outcome, setOutcome] = useState<Outcome>(null);

  async function run() {
    setBusy(true);
    setOutcome(null);
    setOutcome(await reread());
    setBusy(false);
  }

  return (
    <div className="flex max-w-xs flex-col items-end gap-1 text-right">
      <div className="flex flex-wrap items-center justify-end gap-2">
        <Button
          size="sm"
          variant="outline"
          disabled={busy}
          onClick={() => void run()}
        >
          다시 읽기
        </Button>
        {children}
      </div>
      <p className="text-xs text-muted-foreground">
        데이터베이스에서 직접 고친 값을 서버에 바로 반영합니다.
      </p>
      {outcome === null ? null : outcome.kind === "done" ? (
        <p role="status" className="text-sm">
          {`다시 읽었어요 (${formatWhen(outcome.at)})`}
        </p>
      ) : outcome.kind === "kept" ? (
        <Notice variant="warning" role="alert" className="text-left">
          {`다시 읽지 못해 옛 값을 계속 써요: ${outcome.names.map(cacheLabel).join(", ")}`}
        </Notice>
      ) : (
        <Notice variant="error" role="alert" className="text-left">
          {outcome.text}
        </Notice>
      )}
    </div>
  );
}
