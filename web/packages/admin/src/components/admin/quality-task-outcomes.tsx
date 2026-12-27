"use client";

import { useCallback, useEffect, useState } from "react";
import { EmptyState } from "@fos/shared/components/ui/empty-state.tsx";
import {
  ListSkeleton,
  LoadFailure,
} from "@fos/shared/components/ui/page-state.tsx";
import {
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableHeader,
  TableRow,
} from "@fos/shared/components/ui/table.tsx";
import {
  fetchTaskOutcomes,
  type TaskOutcomeReport,
  type TaskOutcomeWeek,
} from "../../lib/quality-api.ts";

const NUMBER = new Intl.NumberFormat("ko-KR");

function rate(week: TaskOutcomeWeek): string {
  return week.oneShotRate === null
    ? "-"
    : `${Math.round(week.oneShotRate * 100)}%`;
}

function tokens(week: TaskOutcomeWeek): string {
  return week.tokensPerTask === null ? "-" : NUMBER.format(week.tokensPerTask);
}

/**
 * 품질의 「운영 지표」 탭의 맡긴 일 칸이다(docs/features/memory/task-knowledge/spec.md 의 REQ9).
 * 플러그인마다 주별 일 수, 한 번에 끝난 비율, 일당 token 과 아직 판정하지 않은 일 수를 보인다.
 * 모든 그룹을 합친 값이라 사용자와 대화는 그리지 않는다.
 */
export function QualityTaskOutcomes() {
  const [report, setReport] = useState<TaskOutcomeReport | null>(null);
  const [failed, setFailed] = useState(false);
  const [attempt, setAttempt] = useState(0);

  useEffect(() => {
    let cancelled = false;
    void fetchTaskOutcomes()
      .then(async (response) =>
        response.ok ? ((await response.json()) as TaskOutcomeReport) : null,
      )
      .catch(() => null)
      .then((next) => {
        if (cancelled) return;
        if (next === null) setFailed(true);
        else setReport(next);
      });
    return () => {
      cancelled = true;
    };
  }, [attempt]);

  const reload = useCallback(() => {
    setFailed(false);
    setAttempt((value) => value + 1);
  }, []);

  return (
    <section aria-labelledby="task-outcomes" className="space-y-3">
      <div className="space-y-1">
        <h2 id="task-outcomes" className="text-base font-semibold">
          맡긴 일이 한 번에 끝난 비율
        </h2>
        <p className="text-sm text-muted-foreground">
          사 달라고 맡긴 일이 다시 맡기거나 사람에게 넘기지 않고 결제 화면까지
          간 비율이에요. 모든 사용자를 합쳤고, 사지 않기로 한 일은 비율에서
          빼요.
        </p>
      </div>
      {failed ? (
        <LoadFailure
          message="맡긴 일 판정을 불러오지 못했어요"
          onRetry={reload}
        />
      ) : report === null ? (
        <ListSkeleton />
      ) : report.connectors.length === 0 ? (
        <EmptyState
          title="아직 판정한 일이 없어요"
          description="사 달라고 맡긴 일이 끝나고 하루가 지나면 여기에 보여요."
        />
      ) : (
        report.connectors.map((connector) => (
          <div
            key={connector.connector}
            className="space-y-2"
            data-testid="task-outcome-connector"
          >
            <div className="flex flex-wrap items-baseline justify-between gap-2">
              <h3 className="text-sm font-semibold">{connector.title}</h3>
              <span className="text-xs text-muted-foreground">
                판정 대기 {NUMBER.format(connector.pending)}건
              </span>
            </div>
            <div className="min-w-0 rounded-md border border-border bg-card">
              <Table aria-label={`${connector.title} 주별 판정`}>
                <TableHeader className="bg-muted">
                  <TableRow className="hover:bg-transparent">
                    <TableHead scope="col" className="px-3">
                      주
                    </TableHead>
                    <TableHead scope="col" className="px-3 text-right">
                      일 수
                    </TableHead>
                    <TableHead scope="col" className="px-3 text-right">
                      한 번에 끝남
                    </TableHead>
                    <TableHead scope="col" className="px-3 text-right">
                      일당 token
                    </TableHead>
                  </TableRow>
                </TableHeader>
                <TableBody>
                  {connector.weeks.map((week) => (
                    <TableRow
                      key={week.weekStart}
                      data-testid="task-outcome-week"
                    >
                      <TableCell className="px-3">
                        {week.weekStart} 주
                        {week.playbookVersions?.length ? (
                          <div className="text-xs text-muted-foreground">
                            작업 지식 {week.playbookVersions.join(", ")}
                          </div>
                        ) : null}
                        {week.playbookChangeDates?.length ? (
                          <div className="text-xs text-muted-foreground">
                            공용 파일 변경 {week.playbookChangeDates.join(", ")}
                          </div>
                        ) : null}
                      </TableCell>
                      <TableCell className="px-3 text-right tabular-nums">
                        {NUMBER.format(week.tasks)}
                      </TableCell>
                      <TableCell className="px-3 text-right tabular-nums">
                        {rate(week)}
                      </TableCell>
                      <TableCell className="px-3 text-right tabular-nums">
                        {tokens(week)}
                      </TableCell>
                    </TableRow>
                  ))}
                </TableBody>
              </Table>
            </div>
          </div>
        ))
      )}
    </section>
  );
}
