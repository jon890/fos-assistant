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
import { bareName, isReadableDetail } from "@/lib/tool-label";
import { Markdown } from "@/components/chat/markdown";
import { GiveBackButton } from "@/components/browser/give-back-button";
import {
  HELD_WAIT_TEXT,
  HeldWaitNote,
} from "@/components/browser/held-wait-note";
import { ActivityKindIcon } from "./activity-icon";
import { memoryLines } from "./activity-memory";
import { giveBackKey, heldWaitOf } from "./activity-browser-wait";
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
type MemoryUseActions = (use: MemoryUse) => ReactNode;

/**
 * 「기억을 떠올렸어요」 줄 아래에 그때 읽은 기억의 제목을 둔다(사용자 결정 2026-12-01).
 *
 * <p>제목은 사용자나 모델이 쓴 글이라 평문으로만 그린다(ADR-009). 기억마다 「관련 없음」, 「틀림」 단추를 붙인다.
 */
function MemoryUseList({
  uses,
  actions,
}: {
  uses: MemoryUse[];
  actions?: MemoryUseActions;
}) {
  return (
    <ul
      data-testid="activity-memory-uses"
      className="mt-0.5 flex flex-col gap-0.5 text-xs text-muted-foreground"
    >
      {uses.map((use) => (
        <li
          key={use.memoryId}
          data-testid="activity-memory-use"
          className="flex flex-wrap items-baseline gap-x-2"
        >
          <span className="min-w-0 break-words text-foreground-soft">
            {use.title}
          </span>
          {use.scope === "GROUP" ? <span>그룹</span> : null}
          {actions?.(use)}
        </li>
      ))}
    </ul>
  );
}

/**
 * 작업 과정의 줄들이다.
 *
 * <p>`memoryUses` 를 주면 그 답이 읽은 기억을 「기억을 떠올렸어요」 줄에 붙인다. 붙일 줄이 없는 기억은 맨 끝에 같은 문장의 줄 하나로 모은다.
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
  return (
    <ol className="flex min-w-0 flex-col gap-2" aria-label="작업 과정">
      {items.map((item) => {
        const seconds =
          item.durationMs !== null && item.state !== "running"
            ? formatSeconds(item.durationMs)
            : null;
        const spoken = item.kind === "interim" ? null : SPOKEN[item.state];
        return (
          <li
            key={item.key}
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
                item.kind === "interim" || item.state === "done"
                  ? "kind"
                  : item.state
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
                  <span className="shrink-0 text-muted-foreground">
                    비서 안내
                  </span>
                ) : null}
                {item.kind === "interim" ? (
                  <div className="min-w-0 break-words">
                    <Markdown density="compact">{item.name}</Markdown>
                  </div>
                ) : (
                  <span className="min-w-0 break-words">
                    {activityLabel(item)}
                  </span>
                )}
                {item.state === "failed" ? (
                  <span className="shrink-0 text-destructive">실패</span>
                ) : null}
                {/* 막힌 호출은 실행하지 않았다. 주문이 나갔다가 깨진 것처럼 읽히지 않게 실패와 다른 말을 쓴다(사용자 결정 2026-12-03). */}
                {item.state === "blocked" ? (
                  <span className="shrink-0 text-destructive">
                    하지 못했어요
                  </span>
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
                <p className="text-muted-foreground">
                  끝나면 이어서 알려 드려요
                </p>
              ) : null}
              {/* 명령과 도구 결과의 원본은 JSON 이나 내부 경로라 대화 화면에서는 그리지 않는다. */}
              {item.kind === "tool" &&
              item.detail &&
              (bareName(item.name) !== "task_knowledge_read" ||
                item.state === "done") &&
              isReadableDetail(item.name) ? (
                <p className="break-words text-muted-foreground">
                  {item.detail}
                </p>
              ) : null}
              {item.key === giveBackKey(items) ? <GiveBackButton /> : null}
              {item.key === heldWaitOf(items)?.key ? (
                <HeldWaitNote
                  text={HELD_WAIT_TEXT}
                  conversationId={heldWaitOf(items)?.conversationId ?? null}
                />
              ) : null}
              {memories.byItem.has(item.key) ? (
                <MemoryUseList
                  uses={memories.byItem.get(item.key)!}
                  actions={memoryUseActions}
                />
              ) : null}
            </div>
          </li>
        );
      })}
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
              className={ICON_CLASS}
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
