import type { components } from "../../build/contracts/control-plane.ts";

export type CleanupReason = components["schemas"]["TaskKnowledgeCleanupReason"];

const LABELS: Record<CleanupReason, string> = {
  STALE: "오래 쓰지 않음",
  OVERLAP: "같은 사이트에 요령이 많음",
  FAILED: "실패가 이어짐",
  COMMON_OVERLAP: "브라우저 공통과 겹친 줄이 남아 있음",
};

export function cleanupReasonText(reasons: readonly CleanupReason[]) {
  return reasons.map((reason) => LABELS[reason]).join(" · ");
}
