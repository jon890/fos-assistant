import type { components } from "@/lib/contracts/generated/control-plane";
import { formatServiceCalendarDay } from "@/lib/service-time";
import { Card } from "@/components/ui/card";
import {
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableHeader,
  TableRow,
} from "@/components/ui/table";

export type ResponseTimeBundle =
  components["schemas"]["ResponseTimeBundleView"];

type Metric = components["schemas"]["ResponseTimeMetricView"];

/** 밀리초를 `1.8초` 처럼 초로 그린다. 값이 없으면 대시다. */
export function seconds(ms: number | null): string {
  return ms === null ? "-" : `${(ms / 1000).toFixed(1)}초`;
}

/** 중앙값과 90번째 백분위를 한 줄로 그린다. 잰 실행이 없으면 대시다. */
function metric(value: Metric): string {
  return value.count === 0 || value.medianMs === null
    ? "-"
    : `${seconds(value.medianMs)} / ${seconds(value.p90Ms)}`;
}

/** 묶음에 든 실행의 첫 날짜와 끝 날짜다. 같은 날이면 하루만 적는다. */
function dateRange(bundle: ResponseTimeBundle): string {
  if (bundle.firstDate === null || bundle.lastDate === null) return "-";
  const first = formatServiceCalendarDay(bundle.firstDate);
  return bundle.firstDate === bundle.lastDate
    ? first
    : `${first} ~ ${formatServiceCalendarDay(bundle.lastDate)}`;
}

function countLine(bundle: ResponseTimeBundle): string {
  return `${bundle.count}건 · 실패 ${bundle.failed}건 · 취소 ${bundle.cancelled}건`;
}

/** 앞 turn 대기를 뺀 준비 시간이다. 대기가 있었던 실행은 따로 적는다. */
function prepLines(bundle: ResponseTimeBundle): [string, string | null] {
  return [
    seconds(bundle.prepMedianMs),
    bundle.waitCount > 0
      ? `앞 turn 대기 ${bundle.waitCount}건, ${seconds(bundle.waitMedianMs)}`
      : null,
  ];
}

/**
 * 모델 왕복 칸이다. 값이 오지 않은 캐시 비율은 0% 가 아니라 대시로 두고,
 * 캐시 값 없는 왕복과 왕복 기록 없는 실행의 수를 함께 적는다(스펙 REQ10).
 */
function roundTripLines(bundle: ResponseTimeBundle): [string, string[]] {
  const trips = bundle.roundTrips;
  const main =
    trips.perRunMedian === null
      ? "-"
      : `${trips.perRunMedian}회, 왕복당 ${seconds(trips.durationMedianMs)}`;
  const notes = [
    `캐시 읽기 ${trips.cacheReadRatio === null ? "-" : `${Math.round(trips.cacheReadRatio * 100)}%`}`,
  ];
  if (trips.cacheUnknownCalls > 0)
    notes.push(`캐시 값 없음 ${trips.cacheUnknownCalls}건`);
  if (trips.missingRuns > 0)
    notes.push(`왕복 기록 없음 ${trips.missingRuns}건`);
  return [main, notes];
}

/** 한 종류의 묶음 목록이다. 데스크톱은 표, 모바일은 카드로 그린다. 맨 앞 값은 첫 표시다. */
export function ResponseTimeBundles({
  bundles,
}: {
  bundles: readonly ResponseTimeBundle[];
}) {
  return (
    <>
      <Table className="hidden rounded-md bg-card text-left md:table">
        <TableHeader className="text-xs">
          <TableRow className="hover:bg-transparent">
            <TableHead>묶음</TableHead>
            <TableHead className="text-right">
              첫 표시 (중앙값 / 90번째)
            </TableHead>
            <TableHead className="text-right">첫 글자</TableHead>
            <TableHead className="text-right">완료</TableHead>
            <TableHead className="text-right">준비</TableHead>
            <TableHead className="text-right">모델 왕복</TableHead>
          </TableRow>
        </TableHeader>
        <TableBody>
          {bundles.map((bundle) => {
            const [prep, wait] = prepLines(bundle);
            const [trips, notes] = roundTripLines(bundle);
            return (
              <TableRow
                key={bundle.number}
                data-testid="response-time-bundle"
                data-number={bundle.number}
              >
                <TableCell className="py-3">
                  <p className="font-medium">{dateRange(bundle)}</p>
                  <p className="text-xs text-muted-foreground">
                    {countLine(bundle)}
                  </p>
                </TableCell>
                <TableCell className="py-3 text-right font-medium tabular-nums">
                  {metric(bundle.firstDisplay)}
                </TableCell>
                <TableCell className="py-3 text-right tabular-nums">
                  {metric(bundle.firstAnswer)}
                </TableCell>
                <TableCell className="py-3 text-right tabular-nums">
                  {metric(bundle.completed)}
                </TableCell>
                <TableCell className="py-3 text-right tabular-nums">
                  <p>{prep}</p>
                  {wait ? (
                    <p className="text-xs text-muted-foreground">{wait}</p>
                  ) : null}
                </TableCell>
                <TableCell className="py-3 text-right tabular-nums">
                  <p>{trips}</p>
                  {notes.map((note) => (
                    <p key={note} className="text-xs text-muted-foreground">
                      {note}
                    </p>
                  ))}
                </TableCell>
              </TableRow>
            );
          })}
        </TableBody>
      </Table>
      <div className="grid gap-3 md:hidden">
        {bundles.map((bundle) => {
          const [prep, wait] = prepLines(bundle);
          const [trips, notes] = roundTripLines(bundle);
          return (
            <Card
              key={bundle.number}
              className="gap-0 px-4"
              data-testid="response-time-bundle"
              data-number={bundle.number}
            >
              <h4 className="text-base font-semibold">{dateRange(bundle)}</h4>
              <p className="text-xs text-muted-foreground">
                {countLine(bundle)}
              </p>
              <p className="mt-3 text-sm font-medium tabular-nums">
                첫 표시 {metric(bundle.firstDisplay)}
              </p>
              <p className="mt-1 text-sm tabular-nums">
                첫 글자 {metric(bundle.firstAnswer)}
              </p>
              <p className="mt-1 text-sm tabular-nums">
                완료 {metric(bundle.completed)}
              </p>
              <p className="mt-3 text-xs text-muted-foreground tabular-nums">
                준비 {prep}
                {wait ? `, ${wait}` : ""}
              </p>
              <p className="mt-1 text-xs text-muted-foreground tabular-nums">
                모델 왕복 {trips}, {notes.join(", ")}
              </p>
            </Card>
          );
        })}
      </div>
    </>
  );
}
