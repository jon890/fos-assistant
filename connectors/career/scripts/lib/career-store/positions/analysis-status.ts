import type { PositionAnalysisRow } from "./analysis-repository.ts";
import type { PendingAnalysisStatus } from "./schema.ts";

type AnalysisStatus = "fresh" | "new" | "changed" | "stale";

export function analysisStatusOf(
  contentHash: string,
  analyses: PositionAnalysisRow[],
  contextVersion: string,
  contractVersion: number,
  now: string,
): AnalysisStatus {
  const today = now.slice(0, 10);
  const fresh = analyses.some(
    (analysis) =>
      analysis.contentHash === contentHash &&
      analysis.candidateContextVersion === contextVersion &&
      analysis.contractVersion === contractVersion &&
      analysis.validUntil >= today,
  );
  if (fresh) return "fresh";
  if (analyses.length === 0) return "new";
  if (!analyses.some((analysis) => analysis.contentHash === contentHash))
    return "changed";
  return "stale";
}

/** 유효한 분석이 없는 공고의 상태를 정한다. 날짜 만료와 기준 버전이 다른 것을 나눈다. */
export function pendingAnalysisStatusOf(
  contentHash: string,
  analyses: PositionAnalysisRow[],
  contextVersion: string,
  contractVersion: number,
): PendingAnalysisStatus {
  if (analyses.length === 0) return "new";
  const sameContent = analyses.filter(
    (analysis) => analysis.contentHash === contentHash,
  );
  if (sameContent.length === 0) return "changed";
  return sameContent.some(
    (analysis) =>
      analysis.candidateContextVersion === contextVersion &&
      analysis.contractVersion === contractVersion,
  )
    ? "stale"
    : "basis_changed";
}

export function groupAnalyses(
  rows: PositionAnalysisRow[],
): Map<string, PositionAnalysisRow[]> {
  const grouped = new Map<string, PositionAnalysisRow[]>();
  for (const row of rows) {
    const values = grouped.get(row.positionId) ?? [];
    values.push(row);
    grouped.set(row.positionId, values);
  }
  return grouped;
}
