"use client";

import { useState } from "react";
import Link from "next/link";
import { describeFailure } from "@/components/error-message";
import { Button } from "@/components/ui/button";
import { Notice } from "@/components/ui/notice";
import { formatWhen } from "@/lib/format";
import { describeWatchSchedule, watchedDays, type TaskView } from "@/lib/task";
import { pauseTask, resumeTask } from "@/lib/task-api";

/** 마지막 확인 한 줄이다. 상태 글은 화면에서 읽은 글이라 텍스트로만 그린다 */
function checkedLine(task: TaskView): string {
  const seen = task.lastCheck;
  if (seen === null) return "아직 확인하지 않았어요";
  const when = formatWhen(seen.checkedAt);
  if (seen.blocked)
    return `${when} 사이트가 접근을 막아 멈췄어요${seen.state ? `: ${seen.state}` : ""}`;
  return `${when} 확인: ${seen.state ?? "확인하지 못했어요"}`;
}

/** 지켜보는 일 목록이다. 줄마다 멈추거나 다시 켠다. 되돌릴 수 있어 확인 창은 없다 */
export function WatchList({
  watches,
  onChanged,
}: {
  watches: TaskView[];
  /** 상태를 바꿨다. 하루 합계도 바뀌므로 목록을 다시 읽는다 */
  onChanged: () => Promise<void>;
}) {
  const [busy, setBusy] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);

  async function toggle(task: TaskView) {
    if (busy !== null) return;
    setBusy(task.id);
    setError(null);
    try {
      const response =
        task.state === "ACTIVE"
          ? await pauseTask(task.id)
          : await resumeTask(task.id);
      if (response.ok) await onChanged();
      else setError(await describeFailure(response));
    } catch {
      setError("지켜보기 상태를 바꾸지 못했어요. 잠시 뒤 다시 시도해 주세요.");
    } finally {
      setBusy(null);
    }
  }

  return (
    <section aria-labelledby="watch-list-title" className="mb-6">
      <h2 id="watch-list-title" className="mb-2 text-base font-semibold">
        지켜보는 일
      </h2>
      {error ? (
        <Notice variant="error" role="alert" className="mb-2">
          {error}
        </Notice>
      ) : null}
      <ul className="flex flex-col gap-2">
        {watches.map((task) => (
          <li
            key={task.id}
            data-testid="watch-item"
            className="flex items-start gap-3 rounded-md border border-border px-4 py-3"
          >
            <div className="min-w-0 flex-1">
              <Link
                href={`/tasks/${task.id}`}
                prefetch={false}
                className="touch-area block truncate text-sm font-semibold hover:underline"
              >
                {task.title}
              </Link>
              <p className="mt-0.5 text-sm text-muted-foreground">
                {describeWatchSchedule(task.schedule)} · 하루 {task.dailyRuns}번
                · {watchedDays(task.createdAt, new Date())}일째
              </p>
              <p className="mt-0.5 text-sm break-words">{checkedLine(task)}</p>
              {task.lastCheck?.blocked ? (
                <p className="mt-0.5 text-xs text-muted-foreground">
                  다시 켜면 다음 시각에 그 사이트에 다시 가요.
                </p>
              ) : null}
            </div>
            <Button
              variant="outline"
              className="min-h-11 shrink-0"
              aria-label={`${task.title} ${task.state === "ACTIVE" ? "멈추기" : "다시 켜기"}`}
              loading={busy === task.id}
              loadingText="바꾸는 중"
              onClick={() => void toggle(task)}
            >
              {task.state === "ACTIVE" ? "멈추기" : "다시 켜기"}
            </Button>
          </li>
        ))}
      </ul>
    </section>
  );
}
