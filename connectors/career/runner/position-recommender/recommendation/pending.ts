/** 분석 대기 공고를 까닭별로 나눈다. 리포트, 요약과 최종화 출력이 같은 이름과 순서를 쓴다. */
import type { PendingReason } from "../../lib/career-store/positions/schema.ts";
import type { PendingCandidateType, RecommendationRunType } from "./schema.ts";

const PENDING_REASONS: ReadonlyArray<{ reason: PendingReason; label: string }> =
  [
    { reason: "not_selected", label: "큐에 뽑히지 않음" },
    { reason: "body_missing", label: "본문 보완 필요" },
    { reason: "analysis_failed", label: "분석 실패" },
  ];

/** 공고가 있는 까닭만 정한 순서로 돌려준다. */
export function pendingGroups(candidates: PendingCandidateType[]) {
  return PENDING_REASONS.map(({ reason, label }) => ({
    label,
    items: candidates.filter((item) => item.pendingReason === reason),
  })).filter((group) => group.items.length > 0);
}

/** `3건(큐에 뽑히지 않음 2건, 본문 보완 필요 1건)` 꼴이다. 대기가 없으면 `0건` 이다. */
export function pendingSummary(candidates: PendingCandidateType[]): string {
  const parts = pendingGroups(candidates).map(
    (group) => `${group.label} ${group.items.length}건`,
  );
  return parts.length === 0
    ? "0건"
    : `${candidates.length}건(${parts.join(", ")})`;
}

/** 활성 공고를 나눈 건수 한 문장. JSON 과 HTML 의 요약이 함께 쓴다. */
export function analysisSummaryLine(
  summary: RecommendationRunType["analysisSummary"],
  pendingCandidates: PendingCandidateType[],
): string {
  return `활성 공고 ${summary.activeCount}건 중 이번 실행 분석 ${summary.analyzedNowCount}건, 재사용 ${summary.reusedCount}건, 이전 기준 ${summary.previousBasisCount}건, 대기 ${pendingSummary(pendingCandidates)}입니다.`;
}
