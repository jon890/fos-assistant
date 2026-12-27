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
  fetchBrowserGuide,
  type BrowserGuideReport,
  type BrowserGuideWeek,
} from "../../lib/quality-api.ts";

const NUMBER = new Intl.NumberFormat("ko-KR");

function rate(week: BrowserGuideWeek): string {
  return week.rate === null ? "-" : `${Math.round(week.rate * 100)}%`;
}

function hasRuns(report: BrowserGuideReport): boolean {
  return report.weeks.some((week) => week.runs > 0 || week.undecided > 0);
}

/**
 * 품질의 「운영 지표」 탭의 브라우저 공통 요령 칸이다(docs/features/browser/browser-playbook/spec.md 의 REQ7).
 * 화면 도구를 쓴 실행 가운데 첫 화면 도구 전에 공통 요령을 읽은 비율을 주별로 보이고, 공통 요령이 바뀐 날을 그 주에 적는다.
 * 모든 그룹을 합친 값이라 사용자와 대화는 그리지 않는다.
 */
export function QualityBrowserGuide() {
  const [report, setReport] = useState<BrowserGuideReport | null>(null);
  const [failed, setFailed] = useState(false);
  const [attempt, setAttempt] = useState(0);

  useEffect(() => {
    let cancelled = false;
    void fetchBrowserGuide()
      .then(async (response) =>
        response.ok ? ((await response.json()) as BrowserGuideReport) : null,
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
    setReport(null);
    setAttempt((value) => value + 1);
  }, []);

  return (
    <section aria-labelledby="browser-guide" className="space-y-3">
      <div className="space-y-1">
        <h2 id="browser-guide" className="text-base font-semibold">
          브라우저 일에서 공통 요령을 먼저 읽은 비율
        </h2>
        <p className="text-sm text-muted-foreground">
          화면 도구를 쓴 실행 가운데 첫 화면 도구를 쓰기 전에 브라우저 공통
          요령을 읽은 비율이에요. 같은 대화의 앞 답에서 읽었어도 읽은 것으로
          세요. 모든 사용자를 합쳤고, 평가 사용자의 실행은 빼요.
        </p>
      </div>
      {failed ? (
        <LoadFailure
          message="공통 요령 읽은 비율을 불러오지 못했어요"
          onRetry={reload}
        />
      ) : report === null ? (
        <ListSkeleton />
      ) : !hasRuns(report) ? (
        <EmptyState
          title="아직 화면 도구를 쓴 실행이 없어요"
          description="비서가 브라우저 화면 도구를 쓰면 주별로 여기에 보여요."
        />
      ) : (
        <div className="min-w-0 rounded-md border border-border bg-card">
          <Table aria-label="공통 요령 주별 읽은 비율">
            <TableHeader className="bg-muted">
              <TableRow className="hover:bg-transparent">
                <TableHead scope="col" className="px-3">
                  주
                </TableHead>
                <TableHead scope="col" className="px-3 text-right">
                  실행 수
                </TableHead>
                <TableHead scope="col" className="px-3 text-right">
                  먼저 읽음
                </TableHead>
                <TableHead scope="col" className="px-3 text-right">
                  판정 못 함
                </TableHead>
              </TableRow>
            </TableHeader>
            <TableBody>
              {report.weeks.map((week) => (
                <TableRow key={week.weekStart} data-testid="browser-guide-week">
                  <TableCell className="px-3">
                    {week.weekStart} 주
                    {week.guideChangeDates.length ? (
                      <div className="text-xs text-muted-foreground">
                        공통 요령 변경 {week.guideChangeDates.join(", ")}
                      </div>
                    ) : null}
                  </TableCell>
                  <TableCell className="px-3 text-right tabular-nums">
                    {NUMBER.format(week.runs)}
                  </TableCell>
                  <TableCell className="px-3 text-right tabular-nums">
                    {rate(week)}
                  </TableCell>
                  <TableCell className="px-3 text-right tabular-nums">
                    {NUMBER.format(week.undecided)}
                  </TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
        </div>
      )}
    </section>
  );
}
