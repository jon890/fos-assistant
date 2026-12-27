import type { AdapterCollectionResult, SourceAdapter } from "../types.ts";

/** 원본 목록이 비어 있으면 사이트가 확인해 준 전체 0건이 있어야 완료로 본다. */
export function readCareersList<Row>(rows: Row[] | undefined, total?: number) {
  if (!Array.isArray(rows)) throw new Error("목록 응답의 꼴이 다르다");
  if (rows.length === 0 && total !== 0)
    throw new Error("목록이 비어 있고 전체 0건을 확인할 수 없다");
  return { rows, listComplete: total === undefined || total === rows.length };
}

export function failedCareersList(
  source: SourceAdapter["id"],
  error: unknown,
  mode: "official-listing" | "official-sitemap" = "official-listing",
): AdapterCollectionResult {
  const message = `${source} 목록: ${error}`;
  return {
    postings: [],
    diagnostics: {
      source,
      status: "failed",
      listComplete: false,
      collectedCount: 0,
      skippedCount: 0,
      failedCount: 1,
      discoveryModes: [mode],
      message,
    },
    errors: [message],
  };
}
