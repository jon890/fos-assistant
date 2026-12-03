"use client";

import { useEffect, useLayoutEffect, useRef, useState } from "react";
import { ChevronRight, CircleAlert, CircleCheck, Square } from "lucide-react";
import { cn } from "cn";
import type { ActivitySummary } from "@/lib/chat-event";
import { formatElapsed, formatSeconds } from "@/lib/format";
import { loadExecutionTree } from "@/lib/execution-tree-load";
import type { MemoryUse } from "@/lib/memory-use-api";
import type { SourceReadSummary } from "@/components/chat/message-types";
import { ActivityReferences } from "./activity-references";
import { MemoryUseFeedback } from "@/components/chat/memory-use-feedback";
import { ActivityTimeline } from "./activity-timeline";
import { isReadableDetail } from "@/lib/tool-label";
import { activitySummaryLabel } from "@/lib/tool-kind";
import { ActivityKindIcon } from "./activity-icon";
import {
  activityLabel,
  fromTree,
  type ActivityItem,
  type ActivityState,
} from "./activity-state";
import {
  activityOutcome,
  activityUses,
  type ActivityOutcome,
} from "./activity-summary";

/** 맨 아래에서 이 값(px) 안이면 사용자가 맨 아래를 보고 있는 것으로 본다. */
const BOTTOM_TOLERANCE_PX = 16;

const OUTCOME_ICON_CLASS = "size-4 shrink-0";

/** 끝난 블록의 접힌 줄 앞에 두는 상태 아이콘이다. */
function OutcomeIcon({ outcome }: { outcome: ActivityOutcome }) {
  if (outcome === "stopped") {
    return (
      <Square
        aria-hidden="true"
        className={cn(OUTCOME_ICON_CLASS, "text-muted-foreground")}
      />
    );
  }
  if (outcome === "failed") {
    return (
      <CircleAlert
        aria-hidden="true"
        className={cn(OUTCOME_ICON_CLASS, "text-destructive")}
      />
    );
  }
  return (
    <CircleCheck
      aria-hidden="true"
      className={cn(OUTCOME_ICON_CLASS, "text-success")}
    />
  );
}

/** 도는 동안의 한 줄이다. 가장 최근 항목의 종류 아이콘, 지금 문장, 읽어도 되는 대상, 걸린 시간이다. */
function RunningLine({
  latest,
  label,
  target,
  elapsed,
}: {
  latest: ActivityItem | null;
  label: string;
  target: string | null;
  elapsed: string;
}) {
  return (
    <>
      <span
        data-testid="activity-signal"
        aria-hidden="true"
        className="flex size-4 shrink-0 items-center justify-center text-signal"
      >
        {latest ? (
          <ActivityKindIcon item={latest} className="size-4" />
        ) : (
          <span className="size-2 rounded-full bg-signal ring-2 ring-pill" />
        )}
      </span>
      <span
        data-testid="activity-current"
        className="flex min-w-0 flex-1 items-baseline gap-2"
      >
        <span className="activity-shimmer min-w-0 shrink truncate">
          {label}
        </span>
        {target ? (
          <span
            data-testid="activity-current-target"
            className="min-w-0 flex-1 truncate font-normal text-muted-foreground"
          >
            {target}
          </span>
        ) : null}
      </span>
      <span className="shrink-0 font-normal text-muted-foreground tabular-nums">
        {elapsed}
      </span>
    </>
  );
}

type Props =
  | {
      mode: "live";
      state: ActivityState;
      expanded: boolean;
      onExpandedChange(value: boolean): void;
      onOpenPanel?(): void;
    }
  | {
      mode: "saved";
      summary: ActivitySummary;
      executionId: number;
      initialExpanded?: boolean;
      cancelled?: boolean;
      /** 끝까지 하지 못한 답이다. 다시 열어도 접힌 줄이 「끝까지 하지 못했어요」 로 시작한다 */
      failed?: boolean;
      /** 끝난 답이 연 원문. 펼친 안쪽 끝에만 그린다 */
      sourceReads?: SourceReadSummary | null;
      /** 끝난 답이 본문을 받은 기억. 「기억을 떠올렸어요」 줄 아래에 그린다 */
      memoryUses?: MemoryUse[];
      /** 기억 단추가 반응을 남길 대화. 없으면 단추를 그리지 않는다 */
      conversationId?: string | null;
      onOpenPanel?(): void;
    };

/** 대화 번호가 있을 때만 기억마다 「관련 없음」, 「틀림」 단추를 붙인다. */
function memoryUseFeedback(conversationId: string | null | undefined) {
  if (!conversationId) return undefined;
  return function MemoryUseActions(use: MemoryUse) {
    return <MemoryUseFeedback conversationId={conversationId} use={use} />;
  };
}

export function ActivityBlock(props: Props) {
  const [savedExpanded, setSavedExpanded] = useState(
    props.mode === "saved" && props.initialExpanded === true,
  );
  const [savedItems, setSavedItems] = useState<ActivityItem[] | null>(null);
  const [loadFailed, setLoadFailed] = useState(false);
  const [loadVersion, setLoadVersion] = useState(0);
  const [now, setNow] = useState(() => Date.now());
  const scrollRef = useRef<HTMLDivElement>(null);
  const atBottomRef = useRef(true);

  useEffect(() => {
    if (props.mode !== "live" || props.state.endedAt !== null) return;
    const timer = window.setInterval(() => setNow(Date.now()), 1_000);
    return () => window.clearInterval(timer);
  }, [props.mode, props.mode === "live" ? props.state.endedAt : null]);

  const expanded = props.mode === "live" ? props.expanded : savedExpanded;
  const executionId = props.mode === "saved" ? props.executionId : null;
  const cancelled = props.mode === "saved" && props.cancelled === true;
  useEffect(() => {
    if (!expanded || executionId === null || savedItems !== null) return;
    let active = true;
    // 첫 읽기가 일시적으로 실패해도 한 번은 저절로 다시 읽는다. 그래도 안 되면 「다시 읽기」 를 보인다.
    loadExecutionTree(executionId, { stopped: () => !active })
      .then((tree) => {
        if (active) {
          setSavedItems(fromTree(tree, { cancelled }));
          setLoadFailed(false);
        }
      })
      .catch(() => {
        if (active) setLoadFailed(true);
      });
    return () => {
      active = false;
    };
  }, [expanded, executionId, cancelled, loadVersion, savedItems]);

  const live = props.mode === "live";
  const running = props.mode === "live" && props.state.endedAt === null;
  const latest = running
    ? props.state.items.findLast(
        (item) => item.state === "running" || item.kind === "interim",
      )
    : null;
  // 끝난 블록의 한 줄은 쓴 것의 종류를 잇는다. 수와 모델과 토큰은 대화에 그리지 않는다.
  const outcome: ActivityOutcome =
    props.mode === "live"
      ? activityOutcome(props.state.items)
      : cancelled
        ? "stopped"
        : props.failed
          ? "failed"
          : "done";
  const summaryLabel = activitySummaryLabel(
    props.mode === "live"
      ? activityUses(props.state.items)
      : (props.summary.uses ?? []),
    outcome,
  );
  const latestLabel = latest
    ? `${latest.kind === "interim" ? "비서 안내: " : ""}${activityLabel(latest)}`
    : "준비하고 있어요";
  // 대상은 사람 말로 쓰인 검색어와 사진 질문만 보인다(ADR-038).
  const latestTarget =
    latest?.kind === "tool" && latest.detail && isReadableDetail(latest.name)
      ? latest.detail
      : null;
  const durationMs =
    props.mode === "saved"
      ? props.summary.durationMs
      : props.state.endedAt === null
        ? null
        : props.state.endedAt - props.state.startedAt;
  // 1초가 안 되는 걸린 시간은 그리지 않는다.
  const duration = durationMs === null ? null : formatSeconds(durationMs);
  const items = live ? props.state.items : savedItems;
  const following = running;

  // 도는 중이고 사용자가 맨 아래를 보고 있을 때만 새 줄을 따라간다. 끝난 답은 맨 위부터 보인다.
  useLayoutEffect(() => {
    const box = scrollRef.current;
    if (!expanded) {
      // 접어도 스크롤 상자는 남는다. 다시 펼치면 처음 펼친 것처럼 보이도록 맨 위로 돌리고 맨 아래를 보는 것으로 되돌린다.
      if (box) box.scrollTop = 0;
      atBottomRef.current = true;
      return;
    }
    if (!following || !box || !atBottomRef.current) return;
    box.scrollTop = box.scrollHeight;
  }, [following, expanded, items?.length]);

  return (
    <div
      data-testid="activity-block"
      data-mode={props.mode}
      className="min-w-0 rounded-lg border border-border bg-card text-foreground-soft"
    >
      <button
        type="button"
        data-testid="activity-toggle"
        aria-expanded={expanded}
        onClick={() =>
          props.mode === "live"
            ? props.onExpandedChange(!expanded)
            : setSavedExpanded(!expanded)
        }
        className="flex min-h-11 w-full min-w-0 items-center gap-2 px-3 text-left text-[0.8125rem] font-medium"
      >
        <span className="sr-only">작업 과정: </span>
        {props.mode === "live" && props.state.endedAt === null ? (
          <>
            <RunningLine
              latest={latest ?? null}
              label={latestLabel}
              target={latestTarget}
              elapsed={formatElapsed(now - props.state.startedAt)}
            />
          </>
        ) : (
          <>
            <OutcomeIcon outcome={outcome} />
            <span className="min-w-0 flex-1 truncate">{summaryLabel}</span>
          </>
        )}
        <ChevronRight
          aria-hidden="true"
          className={cn(
            "size-4 shrink-0 text-muted-foreground transition-transform duration-base ease-out",
            expanded && "rotate-90",
          )}
        />
      </button>
      {/* 하는 일이 바뀔 때 낭독기가 읽는다. 단추 안에 두면 걸린 시간이 바뀔 때마다 읽는다. */}
      <p className="sr-only" aria-live="polite" data-testid="activity-announce">
        {running
          ? `${latestLabel}${latestTarget ? ` ${latestTarget}` : ""}`
          : ""}
      </p>
      {/* 높이가 움직이도록 접힌 동안에도 그려 둔다. 접힌 내용에는 초점과 화면 읽기가 닿지 않게 한다. */}
      <div className="collapsible" data-open={expanded}>
        <div aria-hidden={!expanded} inert={!expanded}>
          <div className="min-w-0 border-t border-border px-3 py-2">
            {items ? (
              <div
                ref={scrollRef}
                data-testid="activity-scroll"
                className="relative max-h-64 overflow-y-auto overscroll-contain"
                onScroll={(event) => {
                  // 접을 때 맨 위로 돌린 것은 사용자가 올려 읽은 것이 아니다.
                  if (!expanded) return;
                  const box = event.currentTarget;
                  atBottomRef.current =
                    box.scrollHeight - box.scrollTop - box.clientHeight <=
                    BOTTOM_TOLERANCE_PX;
                }}
              >
                <ActivityTimeline
                  items={items}
                  memoryUses={
                    props.mode === "saved" ? props.memoryUses : undefined
                  }
                  memoryUseActions={
                    props.mode === "saved"
                      ? memoryUseFeedback(props.conversationId)
                      : undefined
                  }
                />
              </div>
            ) : loadFailed ? (
              <>
                {/* 줄을 읽지 못해도 읽은 기억과 단추는 맨 끝 기억 줄 하나로 보인다 */}
                {props.mode === "saved" && props.memoryUses?.length ? (
                  <ActivityTimeline
                    items={[]}
                    memoryUses={props.memoryUses}
                    memoryUseActions={memoryUseFeedback(props.conversationId)}
                  />
                ) : null}
                <p
                  data-testid="activity-load-error"
                  className="text-xs text-muted-foreground"
                >
                  작업 과정을 읽지 못했어요
                  <button
                    type="button"
                    className="ml-2 underline"
                    onClick={() => {
                      setLoadFailed(false);
                      setLoadVersion((value) => value + 1);
                    }}
                  >
                    다시 읽기
                  </button>
                </p>
              </>
            ) : (
              <p className="text-xs text-muted-foreground">
                작업 과정을 읽고 있어요
              </p>
            )}
            {props.mode === "saved" ? (
              <ActivityReferences sourceReads={props.sourceReads} />
            ) : null}
            {duration !== null || props.onOpenPanel ? (
              <div className="mt-2 flex min-w-0 items-center gap-2 text-xs text-muted-foreground">
                {duration !== null ? (
                  <span
                    data-testid="activity-duration"
                    className="tabular-nums"
                  >
                    걸린 시간 {duration}
                  </span>
                ) : null}
                {props.onOpenPanel ? (
                  <button
                    type="button"
                    data-testid="activity-open-panel"
                    onClick={props.onOpenPanel}
                    className="ml-auto underline underline-offset-4"
                  >
                    자세히 보기
                  </button>
                ) : null}
              </div>
            ) : null}
          </div>
        </div>
      </div>
    </div>
  );
}
