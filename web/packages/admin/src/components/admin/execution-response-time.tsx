"use client";

import { useEffect, useState } from "react";
import type { components } from "@fos/shared/contracts/control-plane";
import { Badge } from "@fos/shared/components/ui/badge.tsx";
import {
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableHeader,
  TableRow,
} from "@fos/shared/components/ui/table.tsx";
import {
  formatDuration,
  formatTokens,
  formatWhen,
} from "@fos/shared/lib/format.ts";

type ResponseTime = components["schemas"]["ExecutionResponseTime"];
type PrepTimes = NonNullable<components["schemas"]["ExecutionPrepTimes"]>;
type ModelSession = components["schemas"]["ExecutionModelSession"];

type LoadState =
  | { kind: "loading" }
  | { kind: "error" }
  | { kind: "ready"; view: ResponseTime };

/** 준비 시간 칸을 화면에서 부르는 말이다. 순서는 응답 시간 추이 설계의 「준비 시간」 표를 따른다. */
const PREP_PARTS: ReadonlyArray<[keyof PrepTimes, string]> = [
  ["waitMs", "앞 turn 대기"],
  ["summaryMs", "대화 요약"],
  ["saveMs", "질문 저장"],
  ["contextMs", "문맥 조립"],
  ["memoryMs", "기억 검색"],
  ["tierMs", "모델 단계 정하기"],
  ["otherMs", "그 밖"],
  ["totalMs", "합계"],
];

function duration(ms: number | null): string {
  return ms === null ? "-" : formatDuration(ms);
}

/** 긴 session 번호는 끝 여덟 글자만 보인다. 전체는 title 로 둔다. */
function shortSession(sessionId: string): string {
  return sessionId.length > 8 ? `…${sessionId.slice(-8)}` : sessionId;
}

/** session 의 보고가 완전한지 알린다. 끝 보고가 없는 것과 왕복이 모자란 것을 나눈다. */
function completeness(session: ModelSession): {
  label: string;
  variant: "success" | "warning";
} {
  if (session.complete) return { label: "보고 완전", variant: "success" };
  if (session.expectedCalls === null)
    return { label: "끝 보고 없음", variant: "warning" };
  return {
    label: `받은 왕복 ${session.calls.length} / 예상 ${session.expectedCalls}`,
    variant: "warning",
  };
}

function Preparation({ view }: { view: ResponseTime }) {
  if (view.preparation === null) {
    return (
      <p className="text-muted-foreground" data-testid="response-prep-empty">
        {view.measured
          ? "Hermes 에 제출하지 못해 준비 시간이 없어요."
          : "준비 시간은 사람이 보낸 대화 turn 에만 재요."}
      </p>
    );
  }
  const prep = view.preparation;
  return (
    <dl
      className="grid grid-cols-2 gap-x-6 gap-y-3 sm:grid-cols-4"
      data-testid="response-prep"
    >
      {PREP_PARTS.map(([key, label]) => (
        <div key={key}>
          <dt className="text-muted-foreground">{label}</dt>
          <dd className={key === "totalMs" ? "font-medium" : undefined}>
            <span className="tabular-nums">{duration(prep[key])}</span>
          </dd>
        </div>
      ))}
    </dl>
  );
}

function SessionCalls({ session }: { session: ModelSession }) {
  const state = completeness(session);
  return (
    <div data-testid="response-session" data-child={session.child}>
      <div className="mb-2 flex min-w-0 flex-wrap items-center gap-x-3 gap-y-1">
        <h4 className="font-medium">
          {session.child ? "하위 에이전트" : "이 실행"}
        </h4>
        <span
          className="font-mono text-xs text-muted-foreground"
          title={session.sessionId}
        >
          {shortSession(session.sessionId)}
        </span>
        <Badge variant={state.variant}>{state.label}</Badge>
      </div>
      {session.complete ? null : (
        <p className="mb-2 text-xs text-muted-foreground">
          보고가 다 오지 않았어요. 받은 왕복만 보여요.
        </p>
      )}
      {session.calls.length === 0 ? (
        <p className="text-muted-foreground">받은 왕복이 없어요.</p>
      ) : (
        <Table className="text-left">
          <TableHeader className="text-xs">
            <TableRow className="hover:bg-transparent">
              <TableHead>turn</TableHead>
              <TableHead>순번</TableHead>
              <TableHead>끝난 시각</TableHead>
              <TableHead className="text-right">걸린 시간</TableHead>
              <TableHead className="text-right">입력</TableHead>
              <TableHead className="text-right">출력</TableHead>
              <TableHead className="text-right">캐시 읽기</TableHead>
            </TableRow>
          </TableHeader>
          <TableBody>
            {session.calls.map((call) => (
              <TableRow
                key={`${call.turn}-${call.sequence}`}
                data-testid="response-call"
              >
                <TableCell className="tabular-nums">{call.turn}</TableCell>
                <TableCell className="tabular-nums">{call.sequence}</TableCell>
                <TableCell className="whitespace-nowrap tabular-nums">
                  {formatWhen(call.endedAt)}
                </TableCell>
                <TableCell className="text-right tabular-nums">
                  {duration(call.durationMs)}
                </TableCell>
                <TableCell className="text-right tabular-nums">
                  {formatTokens(call.inputTokens)}
                </TableCell>
                <TableCell className="text-right tabular-nums">
                  {formatTokens(call.outputTokens)}
                </TableCell>
                <TableCell className="text-right tabular-nums">
                  {call.cacheReadTokens === null ? (
                    <span
                      className="text-muted-foreground"
                      data-testid="cache-unreported"
                    >
                      미보고
                    </span>
                  ) : (
                    formatTokens(call.cacheReadTokens)
                  )}
                </TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
      )}
    </div>
  );
}

function Body({ view }: { view: ResponseTime }) {
  if (!view.measured && view.sessions.length === 0) {
    return (
      <div data-testid="response-time-none">
        <p className="font-medium">기록 없음</p>
        <p className="text-muted-foreground">
          응답 시간 기록이 생기기 전 실행이거나 모델 왕복 보고를 받지 못했어요.
        </p>
      </div>
    );
  }
  return (
    <div className="space-y-5">
      <section>
        <h3 className="mb-2 font-medium">준비 시간</h3>
        <Preparation view={view} />
      </section>
      <section className="space-y-4">
        <h3 className="font-medium">모델 왕복</h3>
        {view.sessions.length === 0 ? (
          <p className="text-muted-foreground">
            모델 왕복 보고를 받지 못했어요.
          </p>
        ) : (
          view.sessions.map((session) => (
            <SessionCalls key={session.sessionId} session={session} />
          ))
        )}
        <p className="text-xs text-muted-foreground">
          다른 에이전트에 맡긴 실행의 왕복은 아래 트리에서 그 실행을 눌러
          상세에서 봐요.
        </p>
      </section>
    </div>
  );
}

/**
 * 관리자 실행 상세의 응답 시간 절이다. 실행 하나의 준비 시간 칸과 session 별 모델 왕복을 그린다(응답 시간 추이 스펙 REQ12).
 *
 * 조회 함수는 여는 곳이 정한다. 사용량 상세는 관리자 자신의 실행을, 품질 상세는 평가 전용 사용자의 실행을 읽는다.
 * 빈 경우 셋을 나눠 그린다. 기록이 생기기 전 실행은 "기록 없음", 보고가 다 오지 않은 session 은 받은 왕복과 함께 불완전 표시,
 * 캐시 읽기를 보고하지 않은 왕복은 0 이 아니라 "미보고" 다.
 */
export function ExecutionResponseTime({
  executionId,
  fetchResponseTime,
}: {
  executionId: number;
  fetchResponseTime: (executionId: number) => Promise<Response>;
}) {
  // 어느 실행을 읽은 결과인지 함께 둔다. 실행이 바뀌면 새 결과가 올 때까지 읽는 중으로 그린다.
  const [loaded, setLoaded] = useState<{
    executionId: number;
    state: LoadState;
  } | null>(null);
  const state: LoadState =
    loaded?.executionId === executionId ? loaded.state : { kind: "loading" };

  useEffect(() => {
    let cancelled = false;
    const settle = (next: LoadState) => {
      if (!cancelled) setLoaded({ executionId, state: next });
    };
    fetchResponseTime(executionId)
      .then(async (response) => {
        if (!response.ok) {
          settle({ kind: "error" });
          return;
        }
        settle({
          kind: "ready",
          view: (await response.json()) as ResponseTime,
        });
      })
      .catch(() => settle({ kind: "error" }));
    return () => {
      cancelled = true;
    };
  }, [executionId, fetchResponseTime]);

  return (
    <section className="mt-5 text-sm" data-testid="execution-response-time">
      <h2 className="mb-2 font-medium">응답 시간</h2>
      {state.kind === "loading" ? (
        <p className="text-muted-foreground">불러오고 있어요.</p>
      ) : state.kind === "error" ? (
        <p className="text-destructive" role="alert">
          응답 시간을 불러오지 못했어요.
        </p>
      ) : (
        <Body view={state.view} />
      )}
    </section>
  );
}
