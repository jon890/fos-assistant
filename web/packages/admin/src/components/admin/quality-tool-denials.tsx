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
  browserDenialLabel,
  fetchToolDenials,
  toolDenialLabel,
  type ToolDenialReport,
} from "../../lib/quality-api.ts";

const NUMBER = new Intl.NumberFormat("ko-KR");

/** 이유 하나와 그 이유로 막은 도구들이다. 차례는 서버가 많은 것부터 정한다. */
function DenialReason({
  value,
}: {
  value: ToolDenialReport["reasons"][number];
}) {
  const label = toolDenialLabel(value.reason);
  return (
    <div data-testid="tool-denial-reason" className="space-y-2">
      <div className="flex items-baseline justify-between gap-3">
        <h3 className="min-w-0 text-sm font-medium">{label}</h3>
        <span className="shrink-0 text-sm tabular-nums">
          {NUMBER.format(value.count)}번
        </span>
      </div>
      <div className="min-w-0 rounded-md border border-border bg-card">
        <Table aria-label={label}>
          <TableHeader className="bg-muted">
            <TableRow className="hover:bg-transparent">
              <TableHead scope="col" className="px-3">
                플러그인
              </TableHead>
              <TableHead scope="col" className="px-3">
                도구
              </TableHead>
              <TableHead scope="col" className="px-3 text-right">
                막은 횟수
              </TableHead>
            </TableRow>
          </TableHeader>
          <TableBody>
            {value.tools.map((tool) => (
              <TableRow
                key={`${tool.connector}/${tool.tool}`}
                data-testid="tool-denial-tool"
              >
                <TableCell className="px-3">{tool.title}</TableCell>
                <TableCell className="px-3 break-all whitespace-normal">
                  {tool.tool}
                </TableCell>
                <TableCell className="px-3 text-right tabular-nums">
                  {NUMBER.format(tool.count)}
                </TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
      </div>
    </div>
  );
}

/** 화면 도구를 막은 이유 하나와 그 이유로 막은 도구들이다. 같은 글을 쓰는 코드가 있어 코드를 늘 함께 보인다. */
function BrowserDenialReason({
  value,
}: {
  value: ToolDenialReport["browser"]["reasons"][number];
}) {
  const label = browserDenialLabel(value.reason);
  return (
    <div data-testid="browser-denial-reason" className="space-y-2">
      <div className="flex items-baseline justify-between gap-3">
        <div className="min-w-0">
          <h3 className="text-sm font-medium">{label}</h3>
          <p className="text-xs break-all text-muted-foreground">
            {value.reason}
          </p>
        </div>
        <span className="shrink-0 text-sm tabular-nums">
          {NUMBER.format(value.count)}번
        </span>
      </div>
      <div className="min-w-0 rounded-md border border-border bg-card">
        <Table aria-label={`${label} (${value.reason})`}>
          <TableHeader className="bg-muted">
            <TableRow className="hover:bg-transparent">
              <TableHead scope="col" className="px-3">
                도구
              </TableHead>
              <TableHead scope="col" className="px-3 text-right">
                막은 횟수
              </TableHead>
            </TableRow>
          </TableHeader>
          <TableBody>
            {value.tools.map((tool) => (
              <TableRow key={tool.tool} data-testid="browser-denial-tool">
                <TableCell className="px-3 break-all whitespace-normal">
                  {tool.tool}
                </TableCell>
                <TableCell className="px-3 text-right tabular-nums">
                  {NUMBER.format(tool.count)}
                </TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
      </div>
    </div>
  );
}

/** 서버가 화면 도구를 막은 횟수다. 플러그인 도구 칸과 같은 응답에서 온다. */
function BrowserDenials({ value }: { value: ToolDenialReport["browser"] }) {
  return (
    <section aria-labelledby="browser-denials" className="space-y-3">
      <div className="space-y-1">
        <h2 id="browser-denials" className="text-base font-semibold">
          서버가 막은 화면 도구
        </h2>
        <p className="text-sm text-muted-foreground">
          최근 30일에 시작한 실행에서 비서가 화면에서 하려던 일을 서버가 막은
          횟수예요. 막은 까닭을 남긴 것만 세고, 접속 실패나 시간 초과는 빼요.
          모든 사용자를 합쳤고, 평가 사용자의 실행은 빼요.
        </p>
      </div>
      {value.reasons.length === 0 ? (
        <EmptyState
          title="최근 30일 동안 막은 화면 도구가 없어요"
          description="서버가 화면 도구를 막으면 이유별로 여기에 보여요."
        />
      ) : (
        <div className="space-y-4">
          {value.reasons.map((reason) => (
            <BrowserDenialReason key={reason.reason} value={reason} />
          ))}
        </div>
      )}
    </section>
  );
}

/**
 * 품질의 「운영 지표」 탭의 막은 도구 칸이다. 서버가 플러그인 도구와 화면 도구를 막은 횟수를 이유마다 묶어 많은 것부터 보인다.
 * 모든 그룹을 합친 값이라 사용자와 대화, 도구에 넘긴 내용은 그리지 않는다.
 */
export function QualityToolDenials() {
  const [report, setReport] = useState<ToolDenialReport | null>(null);
  const [failed, setFailed] = useState(false);
  const [attempt, setAttempt] = useState(0);

  useEffect(() => {
    let cancelled = false;
    void fetchToolDenials()
      .then(async (response) =>
        response.ok ? ((await response.json()) as ToolDenialReport) : null,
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
    <>
      <section aria-labelledby="tool-denials" className="space-y-3">
        <div className="space-y-1">
          <h2 id="tool-denials" className="text-base font-semibold">
            서버가 막은 플러그인 도구
          </h2>
          <p className="text-sm text-muted-foreground">
            최근 30일 동안 비서가 쓰려던 플러그인 도구를 서버가 막은 횟수예요.
            많이 막은 이유부터 보여요. 모든 사용자를 합쳤고, 평가 사용자의
            실행은 빼요.
          </p>
        </div>
        {failed ? (
          <LoadFailure
            message="막은 도구를 불러오지 못했어요"
            onRetry={reload}
          />
        ) : report === null ? (
          <ListSkeleton />
        ) : report.reasons.length === 0 ? (
          <EmptyState
            title="최근 30일 동안 막은 도구가 없어요"
            description="서버가 플러그인 도구를 막으면 이유별로 여기에 보여요."
          />
        ) : (
          <div className="space-y-4">
            {report.reasons.map((reason) => (
              <DenialReason key={reason.reason} value={reason} />
            ))}
          </div>
        )}
      </section>
      {report !== null && <BrowserDenials value={report.browser} />}
    </>
  );
}
