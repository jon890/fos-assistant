import { isIneligibleEmployment, isNonTargetTitle } from "../policy.ts";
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

export function stripCareerHtml(html: string): string {
  return html
    .replace(/<head\b[^>]*>[\s\S]*?<\/head\s*>/gi, " ")
    .replace(/<title\b[^>]*>[\s\S]*?<\/title\s*>/gi, " ")
    .replace(/<script[\s\S]*?<\/script>/gi, " ")
    .replace(/<style[\s\S]*?<\/style>/gi, " ")
    .replace(/<[^>]+>/g, " ");
}

/** 공고를 제외할 근거 없이 본문도 비어 있다면 확인 실패로 기록한다. */
export function missingCareerEvidence(
  body: string,
  title = "",
  excluded = false,
): string | undefined {
  if (
    (body.trim() && body.trim() !== title.trim()) ||
    excluded ||
    isIneligibleEmployment(title) ||
    isNonTargetTitle(title)
  ) {
    return undefined;
  }
  return "읽을 본문이 없어 공고를 확인할 수 없다";
}
