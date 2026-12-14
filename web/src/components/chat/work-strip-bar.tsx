"use client";

import { ChevronRight } from "lucide-react";
import { useEffect, useMemo, useState } from "react";
import { cn } from "cn";
import { taskActive, taskCardKey, type TaskCard } from "@/lib/task-card";
import { workStrip, workStripLabel } from "@/lib/work-strip";
import { touchTarget } from "./touch-target";
import { useMinuteClock } from "./use-minute-clock";

/**
 * 입력창 위 진행 띠다(docs/features/agent/work-in-view/spec.md 의 REQ4, REQ5). 이 대화의 진행 중이거나 확인 필요인 일 카드 가운데 머리가
 * 화면에 보이지 않는 카드를 한 줄로 요약하고, 누르면 그 카드로 간다. 카드 머리가 화면에 들어오면 숨는다.
 *
 * <p>`watch` 가 바뀔 때마다(카드와 메시지가 다시 그려질 때) 카드 머리를 다시 찾아 감시한다. 그려지지 않은 카드(앞 기록)는 화면 밖이다.
 */
export function WorkStripBar({
  cards,
  watch,
  onGo,
}: {
  cards: readonly TaskCard[];
  watch: string;
  onGo: (card: TaskCard) => void;
}) {
  const active = useMemo(() => cards.filter(taskActive), [cards]);
  const visible = useVisibleCardHeads(active.length > 0, watch);
  const offscreen = useMemo(
    () => new Set(active.map(taskCardKey).filter((key) => !visible.has(key))),
    [active, visible],
  );
  const now = useMinuteClock(offscreen.size > 0);
  const strip = workStrip(active, offscreen, now);
  if (strip === null) return null;
  const target = active.find((card) => taskCardKey(card) === strip.key);
  return (
    <div className="px-1">
      <button
        type="button"
        data-testid="work-strip"
        data-task-key={strip.key}
        data-needs-action={strip.needsAction ? "true" : undefined}
        aria-label={`${workStripLabel(strip)}, 카드로 가기`}
        onClick={() => target && onGo(target)}
        className={cn(
          touchTarget,
          "mx-auto mb-2 flex w-full max-w-3xl min-w-0 items-center gap-2 rounded-xl border px-2 py-1.5 text-left text-sm focus-visible:ring-3 focus-visible:ring-ring/50 focus-visible:outline-none",
          strip.needsAction
            ? "border-warning/40 bg-warning/10 hover:bg-warning/15"
            : "border-border bg-card hover:bg-accent",
        )}
      >
        <span
          aria-hidden="true"
          className={cn(
            "grid size-6 shrink-0 place-items-center rounded-lg",
            strip.needsAction
              ? "bg-warning/20 font-bold text-warning"
              : "bg-muted",
          )}
        >
          {strip.needsAction ? (
            "!"
          ) : (
            <span className="size-3.5 animate-spin rounded-full border-2 border-primary/25 border-t-primary motion-reduce:animate-none" />
          )}
        </span>
        <span className="min-w-0 flex-1 truncate" aria-hidden="true">
          <span className="font-medium">{strip.name}</span>
          {strip.stage ? (
            <span
              className={cn(strip.needsAction && "font-medium text-warning")}
            >
              {` · ${strip.stage}`}
            </span>
          ) : null}
          {strip.last ? (
            <span className="text-muted-foreground">{` · ${strip.last}`}</span>
          ) : null}
        </span>
        {strip.elapsed ? (
          <span
            aria-hidden="true"
            className="shrink-0 text-xs text-muted-foreground"
          >
            {strip.elapsed}
          </span>
        ) : null}
        {strip.more > 0 ? (
          <span
            aria-hidden="true"
            data-testid="work-strip-more"
            className="shrink-0 text-xs text-muted-foreground"
          >
            외 {strip.more}건
          </span>
        ) : null}
        <ChevronRight
          aria-hidden="true"
          className="size-4 shrink-0 text-muted-foreground"
        />
      </button>
    </div>
  );
}

/**
 * 화면에 보이는 일 카드 머리의 열쇠다. 카드 머리(`data-testid="task-card-name"`)를 화면에 보이는지 감시한다. 머리가 보이면 몸통이 잘려 있어도
 * 화면 안이다(spec 「화면 밖」). 감시할 카드가 없으면 감시하지 않는다.
 */
function useVisibleCardHeads(enabled: boolean, watch: string) {
  const [visible, setVisible] = useState<ReadonlySet<string>>(new Set());
  useEffect(() => {
    if (!enabled || typeof IntersectionObserver === "undefined") return;
    const shown = new Set<string>();
    const observer = new IntersectionObserver((entries) => {
      for (const entry of entries) {
        const key = headKey(entry.target);
        if (key === null) continue;
        if (entry.isIntersecting) shown.add(key);
        else shown.delete(key);
      }
      setVisible(new Set(shown));
    });
    const heads = document.querySelectorAll(
      '[data-testid="task-card"][data-task-key] [data-testid="task-card-name"]',
    );
    heads.forEach((head) => observer.observe(head));
    // 감시를 새로 시작하면 처음 알림이 올 때까지 앞 값을 둔다. 지운 카드는 처음 알림에 없어 빠진다.
    return () => observer.disconnect();
  }, [enabled, watch]);
  return visible;
}

function headKey(head: Element): string | null {
  return (
    head.closest<HTMLElement>('[data-testid="task-card"]')?.dataset.taskKey ??
    null
  );
}
