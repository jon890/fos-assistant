"use client";

import { useCallback, useState } from "react";
import { FollowUpCard } from "@/components/chat/follow-up-card";
import { FollowUpDialog } from "@/components/chat/follow-up-dialog";
import { useReportOpenFollowUps } from "@/components/shell/todo-dot";
import { Button } from "@/components/ui/button";
import { ListSkeleton, LoadFailure } from "@/components/ui/page-state";
import { readFollowUps, type FollowUpView } from "@/lib/follow-up-api";
import { useReload } from "./use-reload";

/** 기한이 이른 것부터, 기한이 없는 것은 뒤에 둔다. 같으면 서버 순서(만든 순)다. */
function dueOrder(a: FollowUpView, b: FollowUpView): number {
  const due = (row: FollowUpView) =>
    row.dueAt === null ? Number.POSITIVE_INFINITY : Date.parse(row.dueAt);
  return due(a) - due(b);
}

/**
 * 「할 일」 화면 위쪽 「챙기는 할 일」 절이다(todo-screen 스펙 REQ2). 받아들였거나 직접 더한 열린 할 일만 그리고 받아들이기 전 제안은 그리지
 * 않는다. 줄과 단추, 「할 일 더하기」 창은 대화의 할 일 카드와 같은 부품이다. 읽은 열린 수를 메인 내비게이션의 점에 알린다.
 */
export function FollowUpSection() {
  const [adding, setAdding] = useState(false);
  const reportOpen = useReportOpenFollowUps();
  const onReady = useCallback(
    (rows: FollowUpView[] | null) =>
      reportOpen((rows ?? []).filter((row) => row.status === "OPEN").length),
    [reportOpen],
  );
  const { loaded, retry } = useReload(readFollowUps, onReady);
  const open =
    loaded.status === "ready"
      ? (loaded.data ?? [])
          .filter((row) => row.status === "OPEN")
          .sort(dueOrder)
      : [];

  return (
    <section
      aria-labelledby="todo-open-heading"
      data-testid="todo-open"
      className="flex flex-col gap-3"
    >
      <div className="flex flex-wrap items-center justify-between gap-2">
        <h2 id="todo-open-heading" className="text-base font-semibold">
          챙기는 할 일
        </h2>
        <Button variant="outline" size="sm" onClick={() => setAdding(true)}>
          할 일 더하기
        </Button>
      </div>
      {loaded.status === "loading" ? <ListSkeleton rows={2} /> : null}
      {loaded.status === "failed" ? (
        <LoadFailure message={loaded.message} onRetry={retry} />
      ) : null}
      {loaded.status === "ready" && open.length === 0 ? (
        <p className="text-sm text-muted-foreground">챙기는 할 일이 없어요</p>
      ) : null}
      {open.map((row) => (
        <FollowUpCard key={row.id} followUp={row} />
      ))}
      <FollowUpDialog
        open={adding}
        onOpenChange={setAdding}
        followUp={null}
        onSaved={() => setAdding(false)}
      />
    </section>
  );
}
