"use client";

import type { ReactNode } from "react";
import {
  Ban,
  CircleAlert,
  CircleHelp,
  Hourglass,
  LoaderCircle,
  Square,
} from "lucide-react";
import { cn } from "cn";
import { formatSeconds } from "@/lib/format";
import type { MemoryUse } from "@/lib/memory-use-api";
import { Markdown } from "@/components/chat/markdown";
import {
  heldWaitText,
  HeldWaitNote,
} from "@/components/browser/held-wait-note";
import { ActivityKindIcon } from "./activity-icon";
import {
  activityLabel,
  type ActivityItem,
  type ActivityItemState,
} from "./activity-state";

const ICON_CLASS = "size-3.5";

/** 끝난 줄은 종류 아이콘을 보이고, 그 밖의 상태는 상태 아이콘으로 구분한다. */
const MARKS: Record<Exclude<ActivityItemState, "done">, ReactNode> = {
  running: (
    <LoaderCircle
      aria-hidden="true"
      className={`${ICON_CLASS} animate-spin motion-reduce:animate-none`}
    />
  ),
  failed: <CircleAlert aria-hidden="true" className={ICON_CLASS} />,
  blocked: <Ban aria-hidden="true" className={ICON_CLASS} />,
  stopped: (
    <Square aria-hidden="true" className={`${ICON_CLASS} fill-current`} />
  ),
  unfinished: (
    <Square aria-hidden="true" className={`${ICON_CLASS} fill-current`} />
  ),
  "result-missing": <CircleHelp aria-hidden="true" className={ICON_CLASS} />,
  "handed-off": <Hourglass aria-hidden="true" className={ICON_CLASS} />,
};

/** 화면 낭독기에만 읽히는 상태다. 실패와 결과 누락은 글자로 보이므로 여기 없다. */
const SPOKEN: Partial<Record<ActivityItemState, string>> = {
  running: "실행 중",
  done: "끝남",
  stopped: "중지됨",
  unfinished: "끝나지 않음",
};

function markColor(state: ActivityItemState): string {
  return state === "failed" || state === "blocked"
    ? "text-destructive"
    : "text-muted-foreground";
}

/** 기억마다 단추를 그리는 함수다. 부르는 쪽이 대화 번호가 있을 때만 준다. */
export type MemoryUseActions = (use: MemoryUse) => ReactNode;

/**
 * `기억을 떠올렸어요` 줄 아래에 그때 읽은 기억의 제목을 둔다(사용자 결정 2026-12-01).
 *
 * <p>제목은 사용자나 모델이 쓴 글이라 평문으로만 그린다(ADR-009). 기억마다 "관련 없음", "틀림" 단추를 붙인다.
 */
export function MemoryUseList({
  uses,
  actions,
}: {
  uses: MemoryUse[];
  actions?: MemoryUseActions;
}) {
  return (
    <ul
      data-testid="activity-memory-uses"
      className={cn(
        "flex flex-col gap-0.5 text-xs text-muted-foreground",
        actions ? "mt-3" : "mt-0.5",
      )}
    >
      {uses.map((use, index) => (
        <li
          key={`${index}-${use.memoryId}`}
          data-testid="activity-memory-use"
          className={cn(
            "flex flex-wrap gap-x-2",
            // 답하는 단추의 넓힌 자리가 위아래 줄을 덮지 않게 줄 높이를 준다.
            actions ? "min-h-11 items-center" : "items-baseline",
          )}
        >
          <span className="min-w-0 break-words text-foreground-soft">
            {use.title}
          </span>
          {actions?.(use)}
        </li>
      ))}
    </ul>
  );
}

/**
 * 작업 과정 한 줄이다. 비서가 한 일과 맡긴 일이 같이 쓴다(multi-task-card spec DECISION64).
 *
 * <p>`compact` 면 문장을 한 줄로 자르고 아래 덧붙임을 그리지 않는다. 진행 중 카드의 최근 줄이 써서 카드 높이가 흔들리지 않는다.
 */
export function ActivityTimelineItem({
  item,
  memoryUses,
  memoryUseActions,
  heldConversationId,
  compact = false,
}: {
  item: ActivityItem;
  memoryUses?: MemoryUse[];
  memoryUseActions?: MemoryUseActions;
  /** undefined 면 안내를 그리지 않는다. 대화가 없으면 null 이다. */
  heldConversationId?: string | null;
  compact?: boolean;
}) {
  const seconds =
    item.durationMs !== null && item.state !== "running"
      ? formatSeconds(item.durationMs)
      : null;
  const spoken = item.kind === "interim" ? null : SPOKEN[item.state];
  return (
    <li
      data-testid="activity-item"
      data-kind={item.kind}
      data-state={item.state}
      data-tool={item.kind === "tool" ? item.name : undefined}
      className={cn(
        "flex min-w-0 gap-2 text-sm text-foreground-soft",
        item.parent ? "pl-5" : undefined,
      )}
    >
      <span
        aria-hidden="true"
        data-mark={
          item.kind === "interim" || item.state === "done" ? "kind" : item.state
        }
        className={cn(
          "flex h-5 w-4 shrink-0 items-center justify-center",
          item.kind === "interim"
            ? "text-muted-foreground"
            : markColor(item.state),
        )}
      >
        {item.kind === "interim" || item.state === "done" ? (
          <ActivityKindIcon item={item} className={ICON_CLASS} />
        ) : (
          MARKS[item.state]
        )}
      </span>
      {spoken ? <span className="sr-only">{spoken}</span> : null}
      <div className="min-w-0 flex-1">
        <div className="flex min-w-0 items-baseline gap-2">
          {item.kind === "subagent" ? (
            <span className="shrink-0 text-muted-foreground">도우미</span>
          ) : null}
          {item.kind === "interim" ? (
            <span className="shrink-0 text-muted-foreground">비서 안내</span>
          ) : null}
          {item.kind === "interim" ? (
            <div className="min-w-0 break-words">
              <Markdown density="compact">{item.name}</Markdown>
            </div>
          ) : (
            <span
              data-testid="activity-label"
              className={cn(
                "min-w-0",
                compact ? "line-clamp-1 break-all" : "break-words",
              )}
            >
              {activityLabel(item)}
            </span>
          )}
          {item.state === "failed" ? (
            <span className="shrink-0 text-destructive">실패</span>
          ) : null}
          {/* 막힌 호출은 실행하지 않았다. 주문이 나갔다가 깨진 것처럼 읽히지 않게 실패와 다른 말을 쓴다(사용자 결정 2026-12-03). */}
          {item.state === "blocked" ? (
            <span className="shrink-0 text-destructive">하지 못했어요</span>
          ) : null}
          {seconds !== null ? (
            <span className="ml-auto shrink-0 text-muted-foreground tabular-nums">
              {seconds}
            </span>
          ) : null}
        </div>
        {item.state === "result-missing" ? (
          <p className="text-muted-foreground">결과를 받지 못함</p>
        ) : null}
        {item.state === "handed-off" && item.kind === "subagent" ? (
          <p className="text-muted-foreground">끝나면 이어서 알려 드려요</p>
        ) : null}
        {/* 서버가 고른 검색어와 사이트 이름만 온다. 명령과 도구 결과의 원본은 `detail` 에 담기지 않는다. */}
        {item.detail && !compact ? (
          <p
            data-testid="activity-detail"
            className="text-xs break-words text-muted-foreground"
          >
            {item.detail}
          </p>
        ) : null}
        {heldConversationId !== undefined ? (
          <HeldWaitNote
            text={heldWaitText(
              heldConversationId,
              item.detailConversationTitle,
            )}
            conversationId={heldConversationId}
          />
        ) : null}
        {memoryUses && memoryUses.length > 0 ? (
          <MemoryUseList uses={memoryUses} actions={memoryUseActions} />
        ) : null}
      </div>
    </li>
  );
}
