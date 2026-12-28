"use client";

import { useEffect, useRef, useState } from "react";
import Link from "next/link";
import { cn } from "cn";
import { LINK_CLASS } from "@/lib/link-class";
import { Button } from "@/components/ui/button";
import { describeFailure } from "@/components/error-message";
import { WATCH_RESUME } from "@/lib/briefing-resume";
import type { RoomResult } from "@/lib/room";
import type { TaskView } from "@/lib/task";
import { fetchTask, pauseTask } from "@/lib/task-api";
import { resumeNoticeOf, useResume } from "./briefing-resume";

const PAUSE_FAILED = "멈추지 못했어요. 다시 눌러 주세요";

/**
 * 지켜보기 결과 메시지의 단추다(condition-watch 설계 「알리기」, 「이어서 하기」).
 *
 * 지금 멈췄는지는 저장된 메시지가 아니라 작업에서 읽는다. 이미 멈췄거나 종료일까지 다 돌았으면 버튼 자리에 그렇다고 적는다. 사이트가 막아 멈춘 메시지는 이어서 할 것이 없어
 * 지켜보는 일 목록으로 가는 링크만 그린다.
 */
export function WatchActions({
  messageId,
  watch,
}: {
  messageId: number | string | undefined;
  watch: NonNullable<RoomResult["watch"]>;
}) {
  const resume = useResume();
  const pressing = useRef(false);
  const [task, setTask] = useState<TaskView | null>(null);
  const [busy, setBusy] = useState(false);
  const [notice, setNotice] = useState<string | null>(null);

  useEffect(() => {
    if (watch.halted) return;
    let stale = false;
    void fetchTask(watch.taskId)
      .then(async (response) => {
        if (response.ok && !stale) setTask((await response.json()) as TaskView);
      })
      .catch(() => {
        // 상태를 읽지 못하면 멈추는 단추만 그리지 않는다. 목록에서 멈출 수 있다.
      });
    return () => {
      stale = true;
    };
  }, [watch.taskId, watch.halted]);

  /** 응답이 올 때까지 같은 줄의 단추를 다시 받지 않는다. 문구가 있으면 줄 아래에 보인다 */
  async function press(action: () => Promise<string | null>) {
    if (pressing.current) return;
    pressing.current = true;
    setBusy(true);
    setNotice(null);
    try {
      setNotice(await action());
    } finally {
      pressing.current = false;
      setBusy(false);
    }
  }

  async function pause(): Promise<string | null> {
    try {
      const response = await pauseTask(watch.taskId);
      if (!response.ok) return await describeFailure(response);
      setTask((await response.json()) as TaskView);
      return null;
    } catch {
      return PAUSE_FAILED;
    }
  }

  if (watch.halted)
    return (
      <Link
        href="/tasks"
        prefetch={false}
        data-testid="watch-list-link"
        className={cn(LINK_CLASS, "touch-area mt-2 inline-block text-sm")}
      >
        지켜보는 일 보기
      </Link>
    );
  return (
    <div className="mt-2 flex flex-wrap items-center gap-2">
      {resume !== null && typeof messageId === "number" ? (
        <Button
          type="button"
          variant="outline"
          className="min-h-11"
          data-testid="watch-resume"
          disabled={busy}
          onClick={() =>
            void press(async () =>
              resumeNoticeOf(await resume(messageId, WATCH_RESUME)),
            )
          }
        >
          이어서 하기
        </Button>
      ) : null}
      {task?.ended ? (
        <span
          data-testid="watch-ended"
          className="text-sm text-muted-foreground"
        >
          종료일이 지나 끝났어요
        </span>
      ) : task?.state === "ACTIVE" ? (
        <Button
          type="button"
          variant="ghost"
          className="min-h-11"
          data-testid="watch-pause"
          disabled={busy}
          onClick={() => void press(pause)}
        >
          그만 지켜보기
        </Button>
      ) : task?.state === "PAUSED" ? (
        <span
          data-testid="watch-paused"
          className="text-sm text-muted-foreground"
        >
          지켜보기를 멈췄어요
        </span>
      ) : null}
      {notice !== null ? (
        <p
          role="status"
          data-testid="watch-notice"
          className="basis-full text-sm text-foreground-soft"
        >
          {notice}
        </p>
      ) : null}
    </div>
  );
}
