"use client";

import Link from "next/link";
import { useSearchParams } from "next/navigation";
import { useCallback, useEffect, useState } from "react";
import { Badge } from "@fos/shared/components/ui/badge.tsx";
import { EmptyState } from "@fos/shared/components/ui/empty-state.tsx";
import { NativeSelect } from "@fos/shared/components/ui/native-select.tsx";
import { PageFrame } from "@fos/shared/components/ui/page-frame.tsx";
import {
  ListSkeleton,
  LoadFailure,
} from "@fos/shared/components/ui/page-state.tsx";
import { Stat } from "@fos/shared/components/ui/stat.tsx";
import { formatTokens, formatWhen } from "@fos/shared/lib/format.ts";
import { FactList } from "./fact-list.tsx";
import { RunningEval } from "./running-eval.tsx";
import {
  EVAL_CAUSES,
  causeCounts,
  causeText,
  costUnknownText,
  evalCost,
  evalDuration,
  passRate,
  plannedName,
  servedNames,
  totalsChange,
} from "../../../lib/eval-overview.ts";
import {
  evalQuestionHref,
  fetchEvalOverview,
  type EvalOverview,
  type EvalOverviewSource,
} from "../../../lib/quality-api.ts";
import { readJson } from "../../../lib/read-json.ts";

const PERIODS = [7, 14, 30, 90] as const;
const DEFAULT_DAYS = 14;

const ROW = "space-y-3 rounded-md border border-border bg-card p-3 text-sm";

/** 고른 결과를 주소에 남긴다. 새로 고치거나 문항에서 돌아와도 그대로다. 기본인 운영만이면 주소에 적지 않는다. */
function setSourceAddress(source: EvalOverviewSource) {
  window.history.replaceState(
    null,
    "",
    source === "ALL" ? "/admin/quality?source=ALL" : "/admin/quality",
  );
}

/** 계속 막히는 문항이다. 순서는 서버가 준 그대로다. */
function StuckQuestions({
  stuck,
  source,
}: {
  stuck: EvalOverview["stuck"];
  source: EvalOverviewSource;
}) {
  return (
    <section aria-labelledby="eval-stuck" className="space-y-3">
      <div className="space-y-1">
        <h2 id="eval-stuck" className="text-base font-semibold">
          계속 막히는 문항
        </h2>
        <p className="text-sm text-muted-foreground">
          마지막 결과까지 두 번 이상 이어서 통과하지 못한 문항이에요. 건너뛴
          결과는 세지 않아요.
          {source === "ALL" ? " 로컬 결과도 여기에는 세지 않아요." : ""}
        </p>
      </div>
      {stuck.length === 0 ? (
        <EmptyState
          title="계속 막히는 문항이 없어요"
          description="이 기간에 돈 문항 가운데 두 번 이어서 막힌 것이 없어요."
        />
      ) : (
        <ul className="space-y-2">
          {stuck.map((item) => (
            <li
              key={`${item.bundle}/${item.question}`}
              data-testid="eval-stuck"
              className={ROW}
            >
              <div className="space-y-1">
                <div className="flex flex-wrap items-center gap-x-2 gap-y-1">
                  <h3 className="min-w-0 font-medium wrap-anywhere">
                    <Link
                      href={evalQuestionHref(item.bundle, item.question)}
                      prefetch={false}
                      className="touch-area underline underline-offset-4"
                    >
                      {item.question}
                    </Link>
                  </h3>
                  <span className="text-muted-foreground">
                    {item.bundleTitle}
                  </span>
                </div>
                <div className="flex flex-wrap items-center gap-x-2 gap-y-1">
                  <span className="font-medium">{`${item.streak}번 이어서 막힘`}</span>
                  {causeCounts(item.streakCauses).map(({ cause, count }) => (
                    <Badge key={cause} variant={EVAL_CAUSES[cause].variant}>
                      {`${EVAL_CAUSES[cause].label} ${count}번`}
                    </Badge>
                  ))}
                </div>
                <p className="wrap-anywhere text-muted-foreground">
                  {`마지막 까닭: ${causeText(item.lastReasonCode, item.lastRule)}`}
                </p>
              </div>
              <FactList
                facts={[
                  {
                    label: "마지막으로 돈 때",
                    value: formatWhen(item.lastStartedAt),
                    note:
                      item.lastStoppedTurn === null
                        ? "멈춘 차례 기록 없음"
                        : `${item.lastStoppedTurn}번째 차례에서 멈춤`,
                  },
                  {
                    label: "마지막으로 통과한 때",
                    value:
                      item.lastPassedAt === null
                        ? "이 기간에 없음"
                        : formatWhen(item.lastPassedAt),
                    note: `${item.ran}번 가운데 ${item.notPassed}번 막힘`,
                  },
                  { label: "쓴 시간", value: evalDuration(item.elapsedMs) },
                  {
                    label: "쓴 비용",
                    value: evalCost(item),
                    note: costUnknownText(item),
                  },
                ]}
              />
            </li>
          ))}
        </ul>
      )}
    </section>
  );
}

/** 기간의 합계와 앞 기간과의 차이다. */
function Totals({
  current,
  previous,
  source,
}: Pick<EvalOverview, "current" | "previous"> & {
  source: EvalOverviewSource;
}) {
  const change = totalsChange(current, previous);
  const unknown = costUnknownText(current);
  return (
    <section aria-labelledby="eval-totals" className="space-y-3">
      <div className="space-y-1">
        <h2 id="eval-totals" className="text-base font-semibold">
          합계
        </h2>
        <p className="text-sm text-muted-foreground">
          {`평가 ${current.runs}번에서 문항이 ${current.items}번 돌았어요.`}
          {current.skipped > 0
            ? ` 건너뛴 ${current.skipped}번은 세지 않았어요.`
            : ""}{" "}
          시간, 토큰, 비용은 채점에 쓴 것을 빼고 센 값이에요.
          {source === "ALL" ? " 로컬에서 돌린 결과도 함께 셌어요." : ""}
        </p>
      </div>
      <dl className="grid grid-cols-1 gap-3 sm:grid-cols-2">
        <Stat
          label="통과율"
          value={`${passRate(current.passed, current.items)}%`}
          detail={`문항 ${current.items}번 가운데 ${current.passed}번 통과 · ${change.passRate}`}
        />
        <Stat
          label="평가 환경 때문에 재지 못함"
          value={`${current.causes.environment}번`}
          detail="통과율에는 막힌 것으로 들어 있어요"
        />
        <Stat
          label="걸린 시간"
          value={evalDuration(current.elapsedMs)}
          detail={change.elapsed}
        />
        <Stat
          label="비용(API 가격으로 환산)"
          value={evalCost(current)}
          detail={unknown ? `${unknown} · ${change.cost}` : change.cost}
        />
        <Stat
          label="토큰"
          value={formatTokens(current.inputTokens + current.outputTokens)}
          detail={`입력 ${formatTokens(current.inputTokens)} · 출력 ${formatTokens(current.outputTokens)} · ${change.tokens}`}
          className="sm:col-span-2"
        />
      </dl>
    </section>
  );
}

/** 통과하지 못한 까닭이다. 나눔은 서버가 정한 것을 옮겨 적는다. */
function Causes({ causes }: { causes: EvalOverview["causes"] }) {
  return (
    <section aria-labelledby="eval-causes" className="space-y-3">
      <h2 id="eval-causes" className="text-base font-semibold">
        막힌 까닭
      </h2>
      {causes.length === 0 ? (
        <EmptyState
          title="막힌 문항이 없어요"
          description="이 기간에 돈 문항이 모두 통과했어요."
        />
      ) : (
        <ul className="divide-y divide-border rounded-md border border-border bg-card px-3 text-sm">
          {causes.map((row) => (
            <li
              key={`${row.cause}/${row.reasonCode}/${row.rule}`}
              data-testid="eval-cause"
              className="flex flex-wrap items-baseline justify-between gap-x-4 gap-y-1 py-2"
            >
              <span className="flex min-w-0 flex-wrap items-baseline gap-x-2 gap-y-1">
                <Badge variant={EVAL_CAUSES[row.cause].variant}>
                  {EVAL_CAUSES[row.cause].label}
                </Badge>
                <span className="min-w-0 wrap-anywhere">
                  {causeText(row.reasonCode, row.rule)}
                </span>
              </span>
              <span className="text-muted-foreground tabular-nums">
                {[
                  `${row.count}번`,
                  `문항 ${row.questions}개`,
                  `비용 ${evalCost(row)}`,
                  row.costMicros === null ? null : costUnknownText(row),
                ]
                  .filter(Boolean)
                  .join(" · ")}
              </span>
            </li>
          ))}
        </ul>
      )}
    </section>
  );
}

/** 정한 모델마다의 결과다. 정한 모델과 다른 모델이 답했으면 표시를 붙인다. */
function Models({
  models,
  source,
}: {
  models: EvalOverview["models"];
  source: EvalOverviewSource;
}) {
  return (
    <section aria-labelledby="eval-models" className="space-y-3">
      <h2 id="eval-models" className="text-base font-semibold">
        모델
      </h2>
      <ul className="space-y-2">
        {models.map((usage) => (
          <li
            key={JSON.stringify([usage.tier, usage.model])}
            data-testid="eval-model"
            className={ROW}
          >
            <div className="space-y-1">
              <div className="flex flex-wrap items-center gap-x-2 gap-y-1">
                <h3 className="min-w-0 font-medium wrap-anywhere">
                  {`정한 모델: ${plannedName(usage)}`}
                </h3>
                {usage.mismatched > 0 ? (
                  <Badge variant="warning">
                    {`다른 모델이 답함 ${usage.mismatched}번`}
                  </Badge>
                ) : null}
              </div>
              <p className="wrap-anywhere text-muted-foreground">
                {`답한 모델: ${servedNames(usage.served)}`}
              </p>
            </div>
            <FactList
              facts={[
                {
                  label: "통과율",
                  value: `${passRate(usage.passed, usage.ran)}%`,
                  note: `${usage.ran}번 가운데 ${usage.passed}번`,
                },
                {
                  label: "문항 평균 시간",
                  value: evalDuration(usage.averageElapsedMs),
                  note: source === "ALL" ? "로컬 결과는 빼고 냄" : null,
                },
                {
                  label: "토큰",
                  value: formatTokens(usage.inputTokens + usage.outputTokens),
                  note: `입력 ${formatTokens(usage.inputTokens)} · 출력 ${formatTokens(usage.outputTokens)}`,
                },
                {
                  label: "비용",
                  value: evalCost(usage),
                  note: costUnknownText(usage),
                },
              ]}
            />
          </li>
        ))}
      </ul>
    </section>
  );
}

/** 기간과 셀 결과마다 한 번 읽는다. 둘을 바꾸거나 다시 읽으면 앞 요청의 답은 버린다. `version` 이 바뀌어도 다시 읽는다. */
function useEvalOverview(
  days: number,
  source: EvalOverviewSource,
  version: number,
) {
  const [overview, setOverview] = useState<EvalOverview | null>(null);
  const [failed, setFailed] = useState(false);
  const [attempt, setAttempt] = useState(0);

  useEffect(() => {
    let cancelled = false;
    void readJson<EvalOverview>(fetchEvalOverview(days, source)).then(
      (next) => {
        if (cancelled) return;
        setFailed(next === null);
        if (next !== null) setOverview(next);
      },
    );
    return () => {
      cancelled = true;
    };
  }, [days, source, version, attempt]);

  function reload() {
    setFailed(false);
    setAttempt((value) => value + 1);
  }

  return { overview, failed, reload };
}

function OverviewBody({
  days,
  source,
  version,
}: {
  days: number;
  source: EvalOverviewSource;
  version: number;
}) {
  const { overview, failed, reload } = useEvalOverview(days, source, version);
  if (failed)
    return <LoadFailure message="평가 기록을 읽지 못했어요" onRetry={reload} />;
  if (overview === null) return <ListSkeleton />;
  if (overview.current.items === 0)
    return (
      <EmptyState
        title="이 기간에 돈 평가 문항이 없어요"
        description="기간을 늘리거나 평가를 돌리면 막힌 문항과 까닭이 여기에 보여요."
        action={
          <Link
            href="/admin/quality/runs"
            prefetch={false}
            className="touch-area text-sm underline underline-offset-4"
          >
            실행 기록에서 평가 시작하기
          </Link>
        }
      />
    );
  return (
    <div className="space-y-6">
      <StuckQuestions stuck={overview.stuck} source={source} />
      <Totals
        current={overview.current}
        previous={overview.previous}
        source={source}
      />
      <Causes causes={overview.causes} />
      <Models models={overview.models} source={source} />
    </div>
  );
}

/**
 * 품질의 첫 탭 「막힌 곳」 이다. 도는 중인 평가의 자리 아래에 고른 기간에 계속 막히는 문항, 합계와 까닭, 모델을 보인다
 * (docs/features/admin/admin-eval-service/spec.md 의 REQ1~REQ4, REQ6, REQ12).
 */
export function QualityOverview() {
  const source: EvalOverviewSource =
    useSearchParams().get("source") === "ALL" ? "ALL" : "OPERATIONS";
  const [days, setDays] = useState(DEFAULT_DAYS);
  // 보고 있던 평가가 끝나면 그 결과가 든 집계를 다시 읽는다.
  const [ended, setEnded] = useState(0);
  const onEnded = useCallback(() => setEnded((value) => value + 1), []);
  return (
    <PageFrame
      title="막힌 곳"
      description="평가에서 계속 통과하지 못하는 문항과 그 까닭, 쓴 시간과 비용이에요."
      action={
        <>
          <NativeSelect
            aria-label="셀 결과"
            className="w-36"
            value={source}
            onChange={(event) =>
              setSourceAddress(event.target.value as EvalOverviewSource)
            }
          >
            <option value="OPERATIONS">운영만</option>
            <option value="ALL">로컬도 함께</option>
          </NativeSelect>
          <NativeSelect
            aria-label="기간"
            className="w-32"
            value={days}
            onChange={(event) => setDays(Number(event.target.value))}
          >
            {PERIODS.map((period) => (
              <option key={period} value={period}>
                {`최근 ${period}일`}
              </option>
            ))}
          </NativeSelect>
        </>
      }
    >
      <div className="space-y-6">
        <RunningEval onEnded={onEnded} />
        <OverviewBody
          key={`${days}/${source}`}
          days={days}
          source={source}
          version={ended}
        />
      </div>
    </PageFrame>
  );
}
