"use client";

import { useState } from "react";
import { ChevronRight, LoaderCircle } from "lucide-react";
import { cn } from "cn";
import type { MemoryUse } from "@/lib/memory-use-api";
import { GiveBackButton } from "@/components/browser/give-back-button";
import {
  HELD_WAIT_TEXT,
  HeldWaitNote,
} from "@/components/browser/held-wait-note";
import { ActivityKindIcon } from "./activity-icon";
import { memoryLines } from "./activity-memory";
import { giveBackKey, heldWaitOf } from "./activity-browser-wait";
import { groupActivityItems, type ActivityGroup } from "./activity-group";
import {
  ActivityTimelineItem,
  MemoryUseList,
  type MemoryUseActions,
} from "./activity-timeline-item";
import type { ActivityItem } from "./activity-state";

/**
 * 작업 과정의 줄들이다.
 *
 * <p>바로 이은 같은 일은 한 줄로 세고, 그 줄을 누르면 개별 줄이 보인다(사용자 요청 2026-12-10).
 * `memoryUses` 를 주면 그 답이 읽은 기억을 `기억을 떠올렸어요` 줄에 붙인다. 묶인 줄에서는 접혀 있는 동안 그 기억 제목을 함께 보인다.
 * 붙일 줄이 없는 기억은 맨 끝에 같은 문장의 줄 하나로 모은다.
 */
export function ActivityTimeline({
  items,
  memoryUses,
  memoryUseActions,
}: {
  items: ActivityItem[];
  memoryUses?: MemoryUse[];
  memoryUseActions?: MemoryUseActions;
}) {
  const memories = memoryLines(items, memoryUses ?? []);
  const giveBack = giveBackKey(items);
  const held = heldWaitOf(items);
  const [openKeys, setOpenKeys] = useState<ReadonlySet<string>>(
    () => new Set(),
  );
  const toggle = (key: string) =>
    setOpenKeys((current) => {
      const next = new Set(current);
      if (next.has(key)) next.delete(key);
      else next.add(key);
      return next;
    });

  return (
    <ol className="flex min-w-0 flex-col gap-2" aria-label="작업 과정">
      {groupActivityItems(items).map((row) =>
        row.type === "item" ? (
          <ActivityTimelineItem
            key={row.key}
            item={row.item}
            memoryUses={memories.byItem.get(row.item.key)}
            memoryUseActions={memoryUseActions}
            giveBack={row.item.key === giveBack}
            heldConversationId={
              held?.key === row.item.key ? held.conversationId : undefined
            }
          />
        ) : (
          <GroupRow
            key={row.key}
            row={row}
            open={openKeys.has(row.key)}
            onToggle={() => toggle(row.key)}
            memories={memories.byItem}
            memoryUseActions={memoryUseActions}
            giveBack={giveBack}
            held={held}
          />
        ),
      )}
      {memories.orphans.length > 0 ? (
        <li
          data-testid="activity-item"
          data-kind="memory"
          className="flex min-w-0 gap-2 text-sm text-foreground-soft"
        >
          <span
            aria-hidden="true"
            className="flex h-5 w-4 shrink-0 items-center justify-center text-muted-foreground"
          >
            <ActivityKindIcon
              item={{
                key: "memory-orphans",
                kind: "tool",
                name: "memory_read",
                connector: null,
                detail: null,
                model: null,
                inputTokens: null,
                outputTokens: null,
                durationMs: null,
                state: "done",
                pairKey: null,
              }}
              className="size-3.5"
            />
          </span>
          <div className="min-w-0 flex-1">
            <span className="min-w-0 break-words">기억을 떠올렸어요</span>
            <MemoryUseList uses={memories.orphans} actions={memoryUseActions} />
          </div>
        </li>
      ) : null}
    </ol>
  );
}

function GroupRow({
  row,
  open,
  onToggle,
  memories,
  memoryUseActions,
  giveBack,
  held,
}: {
  row: ActivityGroup;
  open: boolean;
  onToggle(): void;
  memories: Map<string, MemoryUse[]>;
  memoryUseActions?: MemoryUseActions;
  giveBack: string | null;
  held: { key: string; conversationId: string | null } | null;
}) {
  const hidesChildren = row.shown.length !== row.items.length;
  const combined = row.items.flatMap((item) => memories.get(item.key) ?? []);
  const showCombined = combined.length > 0 && (hidesChildren || !open);
  const shownKeys = new Set(open ? row.shown.map((item) => item.key) : []);
  const contains = (key: string | null) =>
    key !== null && row.items.some((item) => item.key === key);
  const showGiveBack =
    giveBack !== null && contains(giveBack) && !shownKeys.has(giveBack);
  const showHeld =
    held !== null && contains(held.key) && !shownKeys.has(held.key);
  const running = row.items.some(
    (item) => item.state === "running" || item.state === "handed-off",
  );
  return (
    <li
      data-testid="activity-group"
      className="min-w-0 text-sm text-foreground-soft"
    >
      <button
        type="button"
        data-testid="activity-group-toggle"
        aria-expanded={open}
        onClick={onToggle}
        className="touch-area flex min-w-0 items-baseline gap-2 text-left"
      >
        <ChevronRight
          aria-hidden="true"
          className={cn(
            "size-3.5 shrink-0 translate-y-0.5 text-muted-foreground transition-transform",
            open && "rotate-90",
          )}
        />
        {running ? (
          <LoaderCircle
            aria-hidden="true"
            className="size-3.5 shrink-0 animate-spin motion-reduce:animate-none"
          />
        ) : (
          <ActivityKindIcon item={row.shown[0]!} className="size-3.5" />
        )}
        <span className="min-w-0 break-words">{row.label}</span>
        {row.failure ? (
          <span className="shrink-0 text-destructive">{row.failure}</span>
        ) : null}
      </button>
      {showCombined ? (
        <MemoryUseList uses={combined} actions={memoryUseActions} />
      ) : null}
      {showGiveBack ? <GiveBackButton /> : null}
      {showHeld ? (
        <HeldWaitNote
          text={HELD_WAIT_TEXT}
          conversationId={held?.conversationId ?? null}
        />
      ) : null}
      {open ? (
        <ol className="mt-1 flex min-w-0 flex-col gap-2">
          {row.shown.map((item) => (
            <ActivityTimelineItem
              key={item.key}
              item={item}
              memoryUses={hidesChildren ? undefined : memories.get(item.key)}
              memoryUseActions={memoryUseActions}
              giveBack={item.key === giveBack}
              heldConversationId={
                held?.key === item.key ? held.conversationId : undefined
              }
            />
          ))}
        </ol>
      ) : null}
    </li>
  );
}
