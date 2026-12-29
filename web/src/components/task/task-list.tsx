"use client";

import { SERVICE_TIME_ZONE } from "@/lib/service-time";
import { useCallback, useEffect, useRef, useState } from "react";
import Link from "next/link";
import { describeFailure } from "@/components/error-message";
import { Badge } from "@/components/ui/badge";
import { buttonVariants } from "@/components/ui/button";
import { EmptyState } from "@/components/ui/empty-state";
import { ListSkeleton, LoadFailure } from "@/components/ui/page-state";
import { agentLabel } from "@/lib/format";
import { PAGE_HEADS } from "@/lib/page-head";
import { fetchTasks } from "@/lib/task-api";
import {
  describeSchedule,
  endDateSuffix,
  stateLabel,
  type TaskOverview,
  type TaskView,
} from "@/lib/task";
import { WatchList } from "./watch-list";

export function formatDateTime(value: string): string {
  return new Date(value).toLocaleString("ko-KR", {
    timeZone: SERVICE_TIME_ZONE,
    year: "numeric",
    month: "numeric",
    day: "numeric",
    hour: "2-digit",
    minute: "2-digit",
  });
}

/** 목록을 읽는다. 읽지 못하면 화면에 보일 문장을 돌려준다. */
async function readTasks(): Promise<TaskOverview | string> {
  try {
    const response = await fetchTasks();
    if (!response.ok) return await describeFailure(response);
    return (await response.json()) as TaskOverview;
  } catch {
    return "예약 작업을 읽지 못했어요. 잠시 뒤 다시 시도해 주세요.";
  }
}

/**
 * 다음 실행 한 줄이다. 멈췄거나 끝난 작업은 배지가, 한 번 하는 작업은 시각 줄이 이미 말하므로 그리지 않는다. 켜져 있어도 다시 돌지 않는 작업은 알린다
 */
function NextRun({ task }: { task: TaskView }) {
  if (stateLabel(task) !== null) return null;
  if (task.nextFireAt && task.schedule.type === "ONCE") return null;
  return (
    <span className="mt-0.5 block text-xs text-muted-foreground">
      {task.nextFireAt
        ? `다음 실행 ${formatDateTime(task.nextFireAt)}`
        : "다음 실행 없음"}
    </span>
  );
}

/**
 * 할 일 화면의 예약 묶음이다(docs/features/platform/ui-redesign/spec.md 의 REQ8). 목록은 화면이 열린 뒤 브라우저가 읽는다.
 *
 * <p>예약 목록의 주소로 열었으면(`opened`) 이 묶음을 다 읽고 위의 보드도 다 읽은 뒤(`ready`) 한 번 이 자리로 옮긴다. 읽는 동안
 * 보드가 길어져 자리가 밀리기 때문이다.
 */
export function TaskList({
  opened,
  ready,
}: {
  opened: boolean;
  ready: boolean;
}) {
  const [overview, setOverview] = useState<TaskOverview | null>(null);
  const [error, setError] = useState<string | null>(null);

  const load = useCallback(() => {
    return readTasks().then((result) => {
      if (typeof result === "string") setError(result);
      else {
        setOverview(result);
        setError(null);
      }
    });
  }, []);

  useEffect(() => {
    void load();
  }, [load]);

  const sectionRef = useRef<HTMLElement>(null);
  const moved = useRef(false);
  const settled = ready && (overview !== null || error !== null);
  useEffect(() => {
    if (!opened || !settled || moved.current) return;
    moved.current = true;
    sectionRef.current?.scrollIntoView({ block: "start" });
  }, [opened, settled]);

  /** 다시 읽는 동안 뼈대를 보여 눌린 것이 보이게 한다. */
  function retry() {
    setError(null);
    setOverview(null);
    void load();
  }

  const watches = overview?.tasks.filter((task) => task.kind === "WATCH") ?? [];
  const tasks = overview?.tasks.filter((task) => task.kind !== "WATCH") ?? [];

  // 모두 같은 에이전트가 하면 이름이 고르는 데 도움이 되지 않는다. 지운 에이전트는 알린다(ui-redesign 스펙 REQ10).
  const agents = new Set(tasks.map((task) => task.agentName));
  const showsAgent = agents.size > 1 || agents.has(null);

  return (
    <section
      ref={sectionRef}
      aria-labelledby="task-list-heading"
      data-testid="todo-tasks"
    >
      <div className="mb-3 flex min-h-11 flex-wrap items-center justify-between gap-2">
        <h2 id="task-list-heading" className="text-base font-semibold">
          {PAGE_HEADS.tasks.title}
        </h2>
        <Link href="/tasks/new" className={buttonVariants({ size: "sm" })}>
          새 작업
        </Link>
      </div>
      {error ? (
        <LoadFailure message={error} onRetry={retry} />
      ) : overview === null ? (
        <ListSkeleton />
      ) : overview.tasks.length === 0 ? (
        <EmptyState
          title="아직 예약 작업이 없어요."
          description="정한 시각에 에이전트가 지시대로 일해요."
        />
      ) : (
        <>
          {overview.dailyUsed > 0 ? (
            <p
              data-testid="daily-runs"
              className="mb-4 text-sm text-muted-foreground"
            >
              하루 {overview.dailyLimit}번 가운데 {overview.dailyUsed}번을 쓰고
              있어요
            </p>
          ) : null}
          {watches.length > 0 ? (
            <WatchList watches={watches} onChanged={load} />
          ) : null}
          {watches.length > 0 && tasks.length > 0 ? (
            <h3 className="mb-2 text-sm font-semibold">정한 시각에 하는 일</h3>
          ) : null}
          <ul className="flex flex-col gap-2">
            {tasks.map((task) => (
              <li key={task.id} data-testid="task-item">
                <Link
                  href={`/tasks/${task.id}`}
                  prefetch={false}
                  className="flex flex-wrap items-start gap-x-3 gap-y-2 rounded-lg border border-border bg-card px-4 py-3 hover:bg-accent"
                >
                  {/* 글자를 키워 폭이 모자라면 배지가 아래 줄로 내려가 제목이 줄의 폭을 다 쓴다. */}
                  <span className="min-w-0 flex-1 basis-32">
                    <span className="block text-sm font-semibold break-words">
                      {task.title}
                    </span>
                    <span className="mt-0.5 block text-sm text-muted-foreground">
                      {showsAgent ? `${agentLabel(task.agentName)} · ` : null}
                      {describeSchedule(task.schedule)}
                      {endDateSuffix(task.schedule)}
                    </span>
                    <NextRun task={task} />
                  </span>
                  {stateLabel(task) === null ? null : (
                    <Badge variant="outline">{stateLabel(task)}</Badge>
                  )}
                </Link>
              </li>
            ))}
          </ul>
        </>
      )}
    </section>
  );
}
