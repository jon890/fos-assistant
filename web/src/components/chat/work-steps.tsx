"use client";

import { ChevronDown } from "lucide-react";
import { useEffect, useEffectEvent, useState } from "react";
import { Button } from "@/components/ui/button";
import { cn } from "cn";
import type { TaskCard } from "@/lib/task-card";
import { stepText, type SubtaskSteps } from "@/lib/work-report";
import type { TaskCardActions } from "./task-card";
import { touchTarget } from "./touch-target";
import { Collapse } from "./collapse";

/** 펼친 작업 과정을 읽은 상태다 */
type StepsView =
  | { kind: "loading" }
  | { kind: "read"; steps: SubtaskSteps }
  | { kind: "failed" };

/**
 * 결과 보기 아래 접힌 `작업 과정 보기(조작 N번)` 다(multi-task-card spec REQ12, DECISION38, DECISION58). N 은 카드 응답의 조작 수이고,
 * 처음 펼칠 때 그 줄의 작업 과정을 한 번 읽는다. 줄은 맡은 에이전트가 적은 목적, 없으면 지금 도구 문구다. 읽지 못했으면 다시 펼칠 때 다시
 * 읽는다. 읽는 동안 다시 펼쳐 새로 읽기를 시작하면 앞 읽기의 늦은 답은 표지가 달라 버린다.
 *
 * <p>읽은 뒤 조작 수가 바뀌면(이어 간 실행이 도구를 더 썼다) 셈과 목록이 맞게 다시 읽는다(DECISION58). 펼친 동안에는 접지 않고 옛 목록을
 * 둔 채 뒤에서 읽어 바꾸므로 화면이 밀리지 않는다(rule-69). 접혀 있으면 다음에 펼칠 때 읽는다.
 */
export function WorkSteps({
  card,
  subtaskId,
  stepCount,
  actions,
}: {
  card: TaskCard;
  subtaskId: number;
  stepCount: number;
  actions: TaskCardActions;
}) {
  const [open, setOpen] = useState(false);
  const [read, setRead] = useState<{
    token: symbol;
    count: number;
    view: StepsView;
  } | null>(null);
  const readSteps = useEffectEvent(() =>
    actions.subtaskSteps?.(card, subtaskId),
  );
  const staleToken =
    open && read?.view.kind === "read" && read.count !== stepCount
      ? read.token
      : null;
  useEffect(() => {
    if (staleToken === null) return;
    const count = stepCount;
    void readSteps()?.then((steps) => {
      // 못 읽으면 옛 목록을 둔다. 더 늦은 셈의 목록이 먼저 왔으면 앞 셈의 답으로 덮지 않는다.
      if (!steps) return;
      setRead((current) =>
        current?.token === staleToken && current.count < count
          ? { token: staleToken, count, view: { kind: "read", steps } }
          : current,
      );
    });
  }, [staleToken, stepCount]);
  if (stepCount <= 0 || actions.subtaskSteps === undefined) return null;

  async function toggle() {
    const next = !open;
    setOpen(next);
    if (
      !next ||
      (read !== null && read.view.kind !== "failed" && read.count === stepCount)
    )
      return;
    await load();
  }

  async function load() {
    const token = Symbol("subtask-steps");
    const count = stepCount;
    setRead({ token, count, view: { kind: "loading" } });
    const steps = await actions.subtaskSteps?.(card, subtaskId);
    const view: StepsView = steps
      ? { kind: "read", steps }
      : { kind: "failed" };
    setRead((current) =>
      current?.token === token ? { token, count, view } : current,
    );
  }

  return (
    <div data-testid="work-steps" className="mt-2">
      <Button
        type="button"
        variant="link"
        size="xs"
        aria-expanded={open}
        className={cn(touchTarget, "px-0 text-muted-foreground")}
        onClick={() => void toggle()}
      >
        <ChevronDown
          aria-hidden="true"
          className={cn("transition-transform", open ? "rotate-180" : "")}
        />
        {`작업 과정 보기(조작 ${stepCount}번)`}
      </Button>
      {/* 접힐 때도 읽은 목록을 그려 두어 미끄러지듯 접힌다(work-in-view design "접힘 움직임") */}
      <Collapse open={open && read !== null}>
        {read !== null ? <StepsBody view={read.view} /> : null}
      </Collapse>
    </div>
  );
}

function StepsBody({ view }: { view: StepsView }) {
  if (view.kind === "loading")
    return (
      <p className="mt-1 text-xs text-muted-foreground">
        작업 과정을 불러오고 있어요
      </p>
    );
  if (view.kind === "failed")
    return (
      <p role="alert" className="mt-1 text-xs text-destructive">
        작업 과정을 불러오지 못했어요
      </p>
    );
  const { steps, truncated } = view.steps;
  if (steps.length === 0)
    return (
      <p className="mt-1 text-xs text-muted-foreground">작업 과정이 없어요</p>
    );
  return (
    <>
      <ol
        data-testid="work-steps-list"
        className="mt-1 flex list-decimal flex-col gap-1 pl-5 text-xs text-muted-foreground"
      >
        {steps.map((step, index) => (
          <li
            key={index}
            data-testid="work-step"
            className="min-w-0 break-words"
          >
            <span className="text-foreground">{stepText(step)}</span>
            {step.detail ? <span> · {step.detail}</span> : null}
            {step.failed ? (
              <span className="text-destructive"> · 실패했어요</span>
            ) : step.blocked ? (
              <span className="text-warning"> · 막혔어요</span>
            ) : null}
          </li>
        ))}
      </ol>
      {truncated ? (
        <p className="mt-1 text-xs text-muted-foreground">
          {`앞 ${steps.length}번만 보여요`}
        </p>
      ) : null}
    </>
  );
}
