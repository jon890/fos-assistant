"use client";

import { useEffect, useEffectEvent, useState } from "react";
import type { TaskCard } from "@/lib/task-card";
import type { SubtaskLine } from "@/lib/work-card";
import { stepText, type SubtaskStep } from "@/lib/work-report";
import { Collapse } from "./collapse";
import type { TaskCardActions } from "./task-card";
import { WorkSteps } from "./work-steps";

/** 진행 중 줄에 펼쳐 보이는 최근 동작 수다(work-in-view spec DECISION11) */
export const RECENT_STEPS = 3;

/**
 * 진행 중인 일 카드 줄의 최근 동작 세 줄이다(docs/features/agent/work-in-view/spec.md 의 REQ3, DECISION11, DECISION14). 조작 수가
 * 바뀔 때만 마지막 세 줄을 다시 읽고, 읽는 동안에는 앞 세 줄을 두어 카드 높이가 흔들리지 않는다(rule-61). 줄이 끝나면 세 줄을 접는다.
 * 더 앞의 줄이 있으면 "작업 과정 보기" 로 펼친다. 결과 보고가 있는 줄은 보고 아래에 이미 "작업 과정 보기" 가 있어 여기서 그리지 않는다.
 */
export function RecentSteps({
  card,
  line,
  actions,
}: {
  card: TaskCard;
  line: SubtaskLine;
  actions: TaskCardActions;
}) {
  const running = line.state === "RUNNING";
  const count = line.stepCount ?? 0;
  const [read, setRead] = useState<{
    count: number;
    steps: SubtaskStep[];
    truncated: boolean;
  } | null>(null);
  const readLatest = useEffectEvent(() =>
    actions.subtaskSteps?.(card, line.subtaskId, RECENT_STEPS),
  );
  useEffect(() => {
    if (!running || count <= 0) return;
    let live = true;
    void readLatest()?.then((found) => {
      // 못 읽으면 앞 세 줄을 둔다. 더 늦은 셈의 답이 먼저 왔으면 앞 셈의 답으로 덮지 않는다.
      if (!live || !found) return;
      setRead((current) =>
        current !== null && current.count > count
          ? current
          : { count, steps: found.steps, truncated: found.truncated },
      );
    });
    return () => {
      live = false;
    };
  }, [running, count]);
  if (actions.subtaskSteps === undefined) return null;
  const steps = read?.steps ?? [];
  return (
    <Collapse
      open={running && steps.length > 0}
      data-testid="recent-steps"
      data-subtask-id={String(line.subtaskId)}
    >
      <ol className="mt-1 flex flex-col gap-0.5 text-xs text-muted-foreground">
        {steps.map((step, index) => (
          <li
            key={`${read?.count ?? 0}-${index}`}
            data-testid="recent-step"
            className="flex min-w-0 items-start gap-1.5"
          >
            <span
              aria-hidden="true"
              className="mt-[0.4rem] size-1 shrink-0 rounded-full bg-muted-foreground"
            />
            <span className="line-clamp-1 min-w-0 break-words">
              {stepText(step)}
            </span>
          </li>
        ))}
      </ol>
      {read?.truncated && line.report === null ? (
        <WorkSteps
          card={card}
          subtaskId={line.subtaskId}
          stepCount={count}
          actions={actions}
        />
      ) : null}
    </Collapse>
  );
}
