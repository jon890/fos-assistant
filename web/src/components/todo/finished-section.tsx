"use client";

import { useState } from "react";
import { Button } from "@/components/ui/button";
import { ListSkeleton, LoadFailure } from "@/components/ui/page-state";
import {
  foldAgentRows,
  groupByDay,
  type FinishedDay,
  type FinishedWorkView,
} from "@/lib/finished-work";
import { memoryRequest } from "@/lib/memory-api";
import { FinishedRow } from "./finished-row";
import { useReload } from "./use-reload";

function readFinishedWork() {
  return memoryRequest<FinishedWorkView>(
    "/api/finished-work",
    "완료한 일을 읽지 못했어요.",
  );
}

/**
 * 「할 일」 화면 아래쪽 「완료한 일」 절이다(todo-screen 스펙 REQ3). 오늘을 포함한 최근 7일에 끝난 일을 날짜 머리로 묶어 최근 날짜부터 보인다.
 * 무엇이 줄이 되는지는 서버가 정한다.
 */
export function FinishedSection() {
  const { loaded, retry } = useReload(readFinishedWork);
  const days =
    loaded.status === "ready" && loaded.data !== null
      ? groupByDay(loaded.data)
      : [];

  return (
    <section
      aria-labelledby="todo-finished-heading"
      data-testid="todo-finished"
      className="flex flex-col gap-3"
    >
      <h2 id="todo-finished-heading" className="text-base font-semibold">
        완료한 일
      </h2>
      {loaded.status === "loading" ? <ListSkeleton rows={3} /> : null}
      {loaded.status === "failed" ? (
        <LoadFailure message={loaded.message} onRetry={retry} />
      ) : null}
      {loaded.status === "ready" && days.length === 0 ? (
        <p className="text-sm text-muted-foreground">
          최근 7일 동안 끝난 일이 없어요
        </p>
      ) : null}
      {days.map((day) => (
        <DayGroup key={day.day} day={day} />
      ))}
    </section>
  );
}

/** 한 날짜 묶음이다. 「비서가 한 일」 이 다섯 줄을 넘으면 접고 「비서가 한 일 N건 더 보기」 로 펼친다 */
function DayGroup({ day }: { day: FinishedDay }) {
  const [open, setOpen] = useState(false);
  const { shown, hidden } = foldAgentRows(day.items, open);
  const headingId = `finished-day-${day.day}`;
  return (
    <section
      aria-labelledby={headingId}
      data-testid="finished-day"
      data-day={day.day}
      className="flex flex-col gap-2"
    >
      <h3 id={headingId} className="text-sm font-medium text-muted-foreground">
        {day.heading}
      </h3>
      <ul className="flex flex-col gap-2">
        {shown.map((item) => (
          <li key={item.key}>
            <FinishedRow item={item} />
          </li>
        ))}
      </ul>
      {hidden > 0 ? (
        <Button
          variant="ghost"
          size="sm"
          className="self-start"
          onClick={() => setOpen(true)}
        >
          비서가 한 일 {hidden}건 더 보기
        </Button>
      ) : null}
    </section>
  );
}
