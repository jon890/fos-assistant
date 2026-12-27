"use client";

import Link from "next/link";
import { useCallback, useState } from "react";
import { WORK_LOG_PATH } from "@/components/shell/place-of";
import { Button } from "@/components/ui/button";
import { ListSkeleton, LoadFailure } from "@/components/ui/page-state";
import {
  foldAgentRows,
  groupByDay,
  type FinishedDay,
  type FinishedWorkView,
} from "@/lib/finished-work";
import { memoryRequest, type MemoryApiResult } from "@/lib/memory-api";
import { FinishedRow } from "./finished-row";
import type { Loaded } from "./use-reload";

function readFinishedPage(before: string | null) {
  return memoryRequest<FinishedWorkView>(
    before === null
      ? "/api/finished-work"
      : `/api/finished-work?before=${before}`,
    "완료한 일을 읽지 못했어요.",
  );
}

/**
 * 완료 열이 읽은 범위들이다. 처음은 최근 7일이고 「이전 7일 더 보기」 를 누를 때마다 앞 범위의 첫날을 `before` 로 한 범위를 뒤에 더한다
 * (work-tree 스펙 REQ7, 설계 「보드 화면(PR2)」). 다시 읽을 때는 첫 범위부터 차례로 읽어 각 범위의 `before` 를 앞 응답의 `from` 으로
 * 다시 잇는다. 다시 읽는 사이에 서비스 날짜가 바뀌어 첫 범위가 하루 밀려도 범위 사이에 빠지는 날이 없다. 펼친 범위 수는 남는다.
 */
export function useFinishedPages() {
  const [count, setCount] = useState(1);
  const read = useCallback(async (): Promise<
    MemoryApiResult<FinishedWorkView[]>
  > => {
    const pages: FinishedWorkView[] = [];
    let before: string | null = null;
    while (pages.length < count) {
      const result = await readFinishedPage(before);
      if (!result.ok) return result;
      if (result.data === null) break;
      pages.push(result.data);
      if (!result.data.earlier) break;
      before = result.data.from;
    }
    return { ok: true, data: pages };
  }, [count]);
  const more = useCallback(() => setCount((current) => current + 1), []);
  return { read, more, wanted: count };
}

/**
 * 보드의 완료 열이다. 범위마다 끝난 일을 날짜 머리로 묶어 최근 날짜부터 보이고, 끝에 거슬러 볼 기록이 있으면(`earlier`) 「이전 7일 더 보기」 를
 * 둔다. 머리 오른쪽에서 작업 기록을 연다. 무엇이 줄이 되는지는 서버가 정한다.
 */
export function FinishedColumn({
  loaded,
  retry,
  more,
  wanted,
}: {
  loaded: Loaded<FinishedWorkView[]>;
  retry: () => void;
  more: () => void;
  /** 읽으려는 범위 수다. 읽은 수보다 많으면 더 읽는 중이다 */
  wanted: number;
}) {
  const pages = loaded.status === "ready" ? loaded.data : [];
  const last = pages.at(-1);
  // 더 거슬러 볼 기록이 없어 멈춘 경우는 더 읽는 중이 아니다.
  const loadingMore =
    loaded.status === "ready" &&
    pages.length < wanted &&
    last?.earlier === true;
  const count = pages.reduce((sum, page) => sum + page.items.length, 0);
  return (
    <section
      aria-labelledby="todo-finished-heading"
      data-testid="todo-finished"
      className="flex min-w-0 flex-col gap-3 lg:max-h-[calc(100dvh-12rem-var(--menu-top))] lg:overflow-y-auto"
    >
      <div className="flex flex-wrap items-center justify-between gap-2 lg:min-h-11">
        <h2 id="todo-finished-heading" className="text-base font-semibold">
          완료
          {count > 0 ? (
            <span
              className="ml-1 text-muted-foreground"
              data-testid="column-count"
            >
              {count}
            </span>
          ) : null}
        </h2>
        {/* 비서가 한 일의 자세한 기록이다(open-agent-tools spec REQ14). 완료한 일을 읽지 못해도 열 수 있다. */}
        <Link
          href={WORK_LOG_PATH}
          prefetch={false}
          className="touch-area text-sm underline underline-offset-4"
        >
          작업 기록
        </Link>
      </div>
      {loaded.status === "loading" ? <ListSkeleton rows={3} /> : null}
      {loaded.status === "failed" ? (
        <LoadFailure message={loaded.message} onRetry={retry} />
      ) : null}
      {pages.map((page, index) => (
        <Page key={page.from} page={page} first={index === 0} />
      ))}
      {last?.earlier ? (
        <Button
          variant="outline"
          size="sm"
          className="self-start"
          loading={loadingMore}
          onClick={more}
        >
          이전 7일 더 보기
        </Button>
      ) : null}
    </section>
  );
}

/** 한 범위(7일)다. 비었으면 처음 범위는 「최근 7일 동안 끝난 일이 없어요」, 더 읽은 범위는 「이 7일에는 끝난 일이 없어요」 다 */
function Page({ page, first }: { page: FinishedWorkView; first: boolean }) {
  const days = groupByDay(page);
  if (days.length === 0)
    return (
      <p
        data-testid="finished-empty"
        data-from={page.from}
        className="text-sm text-muted-foreground"
      >
        {first
          ? "최근 7일 동안 끝난 일이 없어요"
          : "이 7일에는 끝난 일이 없어요"}
      </p>
    );
  return days.map((day) => <DayGroup key={day.day} day={day} />);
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
