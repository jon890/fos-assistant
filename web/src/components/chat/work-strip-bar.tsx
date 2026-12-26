"use client";

import { ChevronRight } from "lucide-react";
import { useEffect, useMemo, useState } from "react";
import { cn } from "cn";
import { taskActive, taskCardKey, type TaskCard } from "@/lib/task-card";
import { workStrip, workStripLabel } from "@/lib/work-strip";
import { useMinuteClock } from "./use-minute-clock";

/**
 * 입력창 위 진행 띠다(docs/features/agent/work-in-view/spec.md 의 REQ4, REQ5). 이 대화의 진행 중이거나 확인 필요인 일 카드 가운데 머리가
 * 화면에 보이지 않는 카드를 한 줄로 요약하고, 누르면 그 카드로 간다. 카드 머리가 화면에 들어오면 숨는다.
 *
 * <p>`watch` 가 바뀔 때마다(카드와 메시지가 다시 그려질 때) 카드 머리를 다시 찾아 감시한다. `drawn` 에 없는 카드(앞 기록이나 숨은 답 버전)는
 * 그려지지 않아 화면 밖이다. 그린 카드는 감시가 화면 밖이라고 알린 뒤에만 화면 밖으로 센다. 처음 알림 전에 화면 밖으로 세면 화면 안 카드에도
 * 띠가 한 번 그려졌다 사라져 대화 영역이 밀린다(rule-61).
 */
export function WorkStripBar({
  conversationId,
  cards,
  drawn,
  watch,
  onGo,
}: {
  /** 이 대화의 번호다. 대화를 옮기는 동안 남은 앞 대화의 목록을 감시 기준으로 잡지 않게 한다 */
  conversationId: string | null;
  cards: readonly TaskCard[];
  /** 대화에 그린 일 카드의 열쇠다 */
  drawn: ReadonlySet<string>;
  watch: string;
  onGo: (card: TaskCard) => void;
}) {
  const active = useMemo(() => cards.filter(taskActive), [cards]);
  const seen = useCardHeadsInView(active.length > 0, watch, conversationId);
  const offscreen = useMemo(
    () =>
      new Set(
        active
          .map(taskCardKey)
          .filter((key) => !drawn.has(key) || seen.get(key) === false),
      ),
    [active, drawn, seen],
  );
  const now = useMinuteClock(offscreen.size > 0);
  const strip = workStrip(active, offscreen, now);
  const settled = useSettled(strip !== null);
  if (strip === null || !settled) return null;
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
          "touch-area mx-auto mb-2 flex w-full max-w-3xl min-w-0 items-center gap-2 rounded-xl border px-2 py-1.5 text-left text-sm focus-visible:ring-3 focus-visible:ring-ring/50 focus-visible:outline-none",
          strip.needsAction
            ? "border-warning/40 bg-warning-soft hover:border-warning"
            : "border-border bg-card hover:bg-accent",
        )}
      >
        <span
          aria-hidden="true"
          className={cn(
            "grid size-6 shrink-0 place-items-center rounded-lg",
            strip.needsAction
              ? "bg-warning font-bold text-warning-soft"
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
            <span className="text-foreground-soft">{` · ${strip.last}`}</span>
          ) : null}
        </span>
        {strip.elapsed ? (
          <span
            aria-hidden="true"
            className="shrink-0 text-xs text-foreground-soft"
          >
            {strip.elapsed}
          </span>
        ) : null}
        {strip.more > 0 ? (
          <span
            aria-hidden="true"
            data-testid="work-strip-more"
            className="shrink-0 text-xs text-foreground-soft"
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
 * 일 카드 머리가 화면에 보이는지다. 카드 머리(`data-testid="task-card-name"`)를 감시해 열쇠마다 마지막으로 알린 값을 둔다. 머리가 보이면 몸통이
 * 잘려 있어도 화면 안이다(spec 「화면 밖」). 아직 알리지 않은 카드는 값이 없다. 감시를 다시 시작해도 앞 값을 두어 다시 알릴 때까지 띠가 깜빡이지 않는다.
 * 감시할 카드가 없으면 감시하지 않는다.
 */
function useCardHeadsInView(
  enabled: boolean,
  watch: string,
  conversationId: string | null,
) {
  const [seen, setSeen] = useState<ReadonlyMap<string, boolean>>(new Map());
  useEffect(() => {
    if (!enabled || typeof IntersectionObserver === "undefined") return;
    // 대화 목록은 자기 영역 안에서 스크롤해, 창이 아니라 그 영역을 기준으로 본다. 창을 기준으로 보면 입력창이나 머리 줄 뒤에 가린 카드 머리도 보이는 것으로 센다.
    const root = document.querySelector(
      conversationId === null
        ? '[data-testid="message-scroll"]'
        : `[data-testid="message-scroll"][data-conversation-id="${conversationId}"]`,
    );
    if (root === null) return;
    const heads = root.querySelectorAll(
      '[data-testid="task-card"][data-task-key] [data-testid="task-card-name"]',
    );
    // 떠 있는 입력창에 가리는 만큼(아래 안쪽 여백)도 화면 밖으로 본다. 감시를 건 뒤에는 이 폭을 바꿀 수 없어, 입력창 높이가 바뀌면 다시 건다.
    const readCovered = () =>
      Number.parseFloat(getComputedStyle(root).paddingBottom) || 0;
    const watchHeads = (covered: number) => {
      const observer = new IntersectionObserver(
        (entries) => {
          setSeen((previous) => {
            const next = new Map(previous);
            for (const entry of entries) {
              const key = headKey(entry.target);
              if (key !== null) next.set(key, entry.isIntersecting);
            }
            return next;
          });
        },
        { root, rootMargin: `0px 0px -${covered}px 0px` },
      );
      heads.forEach((head) => observer.observe(head));
      return observer;
    };
    let covered = readCovered();
    let observer = watchHeads(covered);
    const resized = new ResizeObserver(() => {
      const next = readCovered();
      if (next === covered) return;
      covered = next;
      observer.disconnect();
      observer = watchHeads(covered);
    });
    resized.observe(root);
    return () => {
      resized.disconnect();
      observer.disconnect();
    };
  }, [enabled, watch, conversationId]);
  return seen;
}

/**
 * 띠를 보일 조건이 잠시 이어졌는가다. 대화를 처음 열 때는 메시지를 받기 전이거나 맨 아래로 내려가기 전이라 화면 안 카드도 잠깐 화면 밖으로 보인다.
 * 그때 띠를 그렸다 지우면 대화 영역이 밀리므로(rule-61) 조건이 `SETTLE_MS` 동안 이어진 뒤에 보인다. 조건이 풀리면 바로 숨는다.
 */
function useSettled(on: boolean): boolean {
  const [settled, setSettled] = useState(false);
  useEffect(() => {
    // 풀릴 때는 다음 작업 차례에 되돌린다. 화면은 `on` 이 거짓이면 이미 숨는다.
    const timer = window.setTimeout(() => setSettled(on), on ? SETTLE_MS : 0);
    return () => window.clearTimeout(timer);
  }, [on]);
  return on && settled;
}

const SETTLE_MS = 400;

function headKey(head: Element): string | null {
  return (
    head.closest<HTMLElement>('[data-testid="task-card"]')?.dataset.taskKey ??
    null
  );
}
