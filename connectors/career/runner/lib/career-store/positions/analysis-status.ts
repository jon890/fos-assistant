import type { PositionAnalysisRow } from "./analysis-repository.ts";
import type { PendingAnalysisStatus } from "./schema.ts";

const PREFERENCES_BASIS = "position-preferences:";

export type PositionAnalysisStatus =
  | "fresh"
  | "new"
  | "changed"
  | "previous_basis";

/**
 * 공고 판의 상태를 정한다. 날짜로 빼지 않는다.
 *
 * 지금 기준의 분석이 있으면 현재다. 없고 다른 확정 선호 분석이 있으면 이전 기준이다.
 * 이번만의 기준 분석은 이전 기준이 아니고, 그 기준으로 도는 실행도 이전 기준을 두지 않는다.
 * 본문이 바뀐 것은 새 공고다.
 */
export function analysisStatusOf(
  contentHash: string,
  analyses: PositionAnalysisRow[],
  contextVersion: string,
  contractVersion: number,
): PositionAnalysisStatus {
  const sameContent = analyses.filter(
    (analysis) => analysis.contentHash === contentHash,
  );
  const current = sameContent.some(
    (analysis) =>
      analysis.candidateContextVersion === contextVersion &&
      analysis.contractVersion === contractVersion,
  );
  if (current) return "fresh";
  if (analyses.length === 0) return "new";
  if (sameContent.length === 0) return "changed";
  if (
    contextVersion.startsWith(PREFERENCES_BASIS) &&
    sameContent.some(
      (analysis) =>
        analysis.contractVersion === contractVersion &&
        analysis.candidateContextVersion.startsWith(PREFERENCES_BASIS) &&
        analysis.candidateContextVersion !== contextVersion,
    )
  ) {
    return "previous_basis";
  }
  return "new";
}

/** 순위와 이전 기준에 없는 공고의 상태다. 새 공고와 본문이 바뀐 공고만 남긴다. */
export function pendingAnalysisStatusOf(
  contentHash: string,
  analyses: PositionAnalysisRow[],
  contextVersion: string,
  contractVersion: number,
): PendingAnalysisStatus {
  const status = analysisStatusOf(
    contentHash,
    analyses,
    contextVersion,
    contractVersion,
  );
  return status === "changed" ? "changed" : "new";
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
