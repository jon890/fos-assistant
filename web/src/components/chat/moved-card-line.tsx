"use client";

import { ChevronRight, ListChecks } from "lucide-react";
import { cn } from "cn";
import { labelIdentity } from "@/lib/delegation";
import { taskCardKey, taskCardName, type TaskCard } from "@/lib/task-card";
import { isMultiWork, workCardName } from "@/lib/work-card";
import { touchTarget } from "./touch-target";

/** 일 카드 머리의 이름이다. 큰 작업 카드는 일 이름, 그 밖은 작업 이름이나 맡은 에이전트 이름이다 */
export function cardTitle(card: TaskCard): string {
  return isMultiWork(card)
    ? workCardName(card)
    : taskCardName(card, labelIdentity(card.agent).name);
}

/**
 * 맨 아래로 옮긴 일 카드의 원래 자리에 남는 한 줄이다(docs/features/agent/work-in-view/spec.md 의 REQ2). 누르면 옮겨 간 카드로 간다.
 * 접힌 일 줄처럼 아이콘, 굵은 이름, 안내, ">" 순이다.
 */
export function MovedCardLine({
  card,
  onGo,
}: {
  card: TaskCard;
  onGo: (card: TaskCard) => void;
}) {
  const name = cardTitle(card);
  return (
    <button
      type="button"
      data-testid="task-card-moved"
      data-task-key={taskCardKey(card)}
      onClick={() => onGo(card)}
      className={cn(
        touchTarget,
        "mt-2 flex w-full min-w-0 items-center gap-2 rounded-lg border border-border px-3 py-2 text-left text-sm hover:bg-accent focus-visible:ring-3 focus-visible:ring-ring/50 focus-visible:outline-none",
      )}
    >
      <ListChecks
        aria-hidden="true"
        className="size-4 shrink-0 text-muted-foreground"
      />
      <span className="min-w-0 truncate">
        <span className="font-medium">{name}</span>
        <span className="text-muted-foreground">
          {" "}
          카드는 맨 아래로 옮겼어요
        </span>
      </span>
      <ChevronRight
        aria-hidden="true"
        className="ml-auto size-4 shrink-0 text-muted-foreground"
      />
    </button>
  );
}
