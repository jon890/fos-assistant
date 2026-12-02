"use client";

import { Button } from "@/components/ui/button";
import { edgeKey, type EdgeCursor } from "@/lib/message-pages";
import type { EdgeStatus } from "./use-message-pages";

/**
 * 받은 범위의 끝 하나다. 감시 요소(`data-page-edge`)이고, 불러오는 중이면 안내를, 실패하면 「다시 시도」 를 보인다
 * (chat-paging 스펙 REQ8).
 */
export function PageEdge({
  cursor,
  status,
  onLoad,
}: {
  cursor: EdgeCursor;
  status: EdgeStatus | undefined;
  onLoad(cursor: EdgeCursor): void;
}) {
  return (
    <li
      data-page-edge={edgeKey(cursor)}
      className="flex min-h-6 items-center justify-center text-xs text-muted-foreground"
    >
      {status === "loading" ? (
        <span role="status">대화를 불러오는 중</span>
      ) : status === "failed" ? (
        <span className="flex items-center gap-2">
          대화를 불러오지 못했어요
          <Button
            type="button"
            variant="link"
            size="xs"
            data-testid="page-retry"
            onClick={() => onLoad(cursor)}
          >
            다시 시도
          </Button>
        </span>
      ) : null}
    </li>
  );
}

/**
 * 받은 두 범위 사이의 아직 받지 않은 기록이다(chat-paging 스펙 REQ4). 위 끝은 그 아래를, 아래 끝은 그 위를 받는다.
 * 사이를 모두 받으면 범위가 합쳐져 사라진다.
 */
export function PageGap({
  after,
  before,
  edgeStatus,
  onLoad,
}: {
  after: number;
  before: number;
  edgeStatus: Record<string, EdgeStatus>;
  onLoad(cursor: EdgeCursor): void;
}) {
  return (
    <>
      <PageEdge
        cursor={{ after }}
        status={edgeStatus[edgeKey({ after })]}
        onLoad={onLoad}
      />
      <li
        data-testid="page-gap"
        className="flex items-center gap-3 text-xs text-muted-foreground"
      >
        <span className="h-px flex-1 bg-border" />
        아직 불러오지 않은 대화
        <span className="h-px flex-1 bg-border" />
      </li>
      <PageEdge
        cursor={{ before }}
        status={edgeStatus[edgeKey({ before })]}
        onLoad={onLoad}
      />
    </>
  );
}
