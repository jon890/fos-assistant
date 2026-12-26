"use client";

import { useRef, useState } from "react";
import type { components } from "@/lib/contracts/generated/control-plane";
import { formatFullTime } from "@/lib/format";
import { recordedTierLabel } from "@/lib/model-tiers";
import { Card } from "@/components/ui/card";
import { EmptyState } from "@/components/ui/empty-state";
import { NativeSelect } from "@/components/ui/native-select";
import { Notice } from "@/components/ui/notice";
import {
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableHeader,
  TableRow,
} from "@/components/ui/table";
import { fetchEvalResponseTimes } from "@/lib/usage-api";
import { seconds } from "./response-time-bundles";

export type EvalBundle = components["schemas"]["EvalBundleView"];

export type EvalResponseTimeRow = components["schemas"]["EvalResponseTimeRow"];

/** 모델을 고정한 평가는 그 모델을, 아니면 실제 돈 단계를 보인다(스펙 DECISION32). */
function runModel(row: EvalResponseTimeRow): string {
  if (row.model) return row.model;
  return row.tier ? recordedTierLabel(row.tier) : "단계 없음";
}

/**
 * 같은 품질 묶음의 평가끼리 문항 응답 시간의 중앙값을 최근 평가부터 한 줄씩 비교한다(스펙 REQ11).
 *
 * 첫 묶음의 비교는 서버가 함께 읽어 온다. 다른 묶음을 고르면 그 묶음만 다시 읽고,
 * 읽기에 성공한 뒤에만 고른 묶음과 줄을 함께 바꾼다. 실패하면 앞 묶음과 줄을 그대로 둔다.
 */
export function EvalResponseTimeSection({
  bundles,
  initialRows,
}: {
  bundles: readonly EvalBundle[];
  /** 첫 묶음의 비교다. 읽지 못했으면 null 이다. */
  initialRows: readonly EvalResponseTimeRow[] | null;
}) {
  // 보이는 줄과 그 묶음은 함께 바꾼다. 다른 묶음은 응답을 읽은 뒤에만 고른 것으로 본다.
  const [shown, setShown] = useState({
    bundleId: bundles[0]?.id ?? "",
    rows: initialRows,
  });
  const [pending, setPending] = useState(false);
  const [failure, setFailure] = useState<string | null>(null);
  const asked = useRef(0);
  const rows = shown.rows;

  async function changeBundle(next: string) {
    const current = ++asked.current;
    setPending(true);
    setFailure(null);
    let failed = false;
    try {
      const response = await fetchEvalResponseTimes(next);
      if (current !== asked.current) return;
      if (!response.ok) {
        failed = true;
        return;
      }
      const nextRows =
        (await response.json()) as readonly EvalResponseTimeRow[];
      // 본문을 읽는 사이 다른 묶음을 골랐으면 이 응답은 버린다.
      if (current !== asked.current) return;
      setShown({ bundleId: next, rows: nextRows });
    } catch {
      failed = true;
    } finally {
      if (current === asked.current) {
        setPending(false);
        if (failed) setFailure("평가 비교를 불러오지 못했어요.");
      }
    }
  }

  return (
    <section
      aria-label="품질 평가 비교"
      data-testid="eval-response-times"
      className="space-y-3"
    >
      <div className="flex flex-wrap items-center justify-between gap-3">
        <h3 className="text-base font-semibold">품질 평가 비교</h3>
        {bundles.length > 0 ? (
          <div className="flex items-center gap-2">
            <label className="flex items-center gap-2 text-sm">
              <span className="shrink-0 text-muted-foreground">묶음</span>
              <NativeSelect
                className="w-auto"
                data-testid="eval-response-time-bundle"
                disabled={pending}
                onChange={(event) => changeBundle(event.target.value)}
                value={shown.bundleId}
              >
                {bundles.map((bundle) => (
                  <option key={bundle.id} value={bundle.id}>
                    {bundle.title}
                  </option>
                ))}
              </NativeSelect>
            </label>
            {/* 자리를 늘 잡아 두어 글이 생겨도 선택 상자와 표가 밀리지 않는다(rule-61). */}
            <span
              className="min-w-[6em] text-sm text-muted-foreground"
              role="status"
            >
              {pending ? "불러오는 중…" : ""}
            </span>
          </div>
        ) : null}
      </div>
      {failure ? (
        <Notice variant="error" role="alert">
          {failure}
        </Notice>
      ) : null}
      {bundles.length === 0 ? (
        <EmptyState
          title="아직 평가 묶음이 없어요"
          description="묶음 파일을 더하면 평가끼리 비교할 수 있어요."
        />
      ) : rows === null ? (
        failure ? null : (
          <Notice variant="error" role="alert">
            평가 비교를 불러오지 못했어요.
          </Notice>
        )
      ) : rows.length === 0 ? (
        <EmptyState
          title="아직 시간을 남긴 평가가 없어요"
          description="이 묶음을 돌리면 평가마다 한 줄씩 쌓여요."
        />
      ) : (
        <EvalRows rows={rows} />
      )}
    </section>
  );
}

/** 평가마다 한 줄이다. 데스크톱은 표, 모바일은 카드로 그린다. */
function EvalRows({ rows }: { rows: readonly EvalResponseTimeRow[] }) {
  return (
    <>
      <Table className="hidden rounded-md bg-card text-left md:table">
        <TableHeader className="text-xs">
          <TableRow className="hover:bg-transparent">
            <TableHead>평가 시각</TableHead>
            <TableHead>단계</TableHead>
            <TableHead className="text-right">첫 표시</TableHead>
            <TableHead className="text-right">첫 글자</TableHead>
            <TableHead className="text-right">완료</TableHead>
            <TableHead className="text-right">잰 문항</TableHead>
          </TableRow>
        </TableHeader>
        <TableBody>
          {rows.map((row) => (
            <TableRow key={row.publicId} data-testid="eval-response-time">
              <TableCell className="py-3 font-medium">
                {formatFullTime(row.startedAt)}
              </TableCell>
              <TableCell className="py-3">{runModel(row)}</TableCell>
              <TableCell className="py-3 text-right font-medium tabular-nums">
                {seconds(row.firstDisplayMedianMs)}
              </TableCell>
              <TableCell className="py-3 text-right tabular-nums">
                {seconds(row.firstAnswerMedianMs)}
              </TableCell>
              <TableCell className="py-3 text-right tabular-nums">
                {seconds(row.completedMedianMs)}
              </TableCell>
              <TableCell className="py-3 text-right tabular-nums">
                {row.measuredItems}개
              </TableCell>
            </TableRow>
          ))}
        </TableBody>
      </Table>
      <div className="grid gap-3 md:hidden">
        {rows.map((row) => (
          <Card
            key={row.publicId}
            className="gap-0 px-4"
            data-testid="eval-response-time"
          >
            <div className="flex items-start justify-between gap-3">
              <h4 className="text-base font-semibold">
                {formatFullTime(row.startedAt)}
              </h4>
              <span className="shrink-0 text-sm text-muted-foreground">
                {runModel(row)}
              </span>
            </div>
            <p className="mt-3 text-sm font-medium tabular-nums">
              첫 표시 {seconds(row.firstDisplayMedianMs)}
            </p>
            <p className="mt-1 text-sm tabular-nums">
              첫 글자 {seconds(row.firstAnswerMedianMs)}, 완료{" "}
              {seconds(row.completedMedianMs)}
            </p>
            <p className="mt-1 text-xs text-muted-foreground">
              잰 문항 {row.measuredItems}개
            </p>
          </Card>
        ))}
      </div>
    </>
  );
}
