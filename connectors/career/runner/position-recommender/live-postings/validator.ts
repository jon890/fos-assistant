// 소스별 상태를 정규화한 뒤 모든 공고에 적용하는 공통 생명주기 경계다.

import type {
  Posting,
  PostingEligibilityDecision,
  PostingEligibilityPolicy,
  PostingRejectionCode,
} from "./types.ts";

const ACTIVE_POSTING_STATUSES: ReadonlySet<Posting["postingStatus"]> = new Set([
  "active",
  "open",
]);

/** `evidence` 는 원티드 공고를 뺄 근거를 고르는 공고 목록이다. */
export function dedupe(
  posts: Posting[],
  evidence: Posting[] = posts,
): Posting[] {
  const seen = new Set<string>();
  const officialRoleKeys = new Set(
    evidence.filter(isOfficialWithBody).map(roleKey),
  );

  return posts.filter((p) => {
    // Official postings with a body are authoritative when the same company and
    // role were also discovered through Wanted. Keep Wanted-only roles intact.
    if (p.source === "wanted" && officialRoleKeys.has(roleKey(p))) return false;
    const urlKey = `${p.source}|url|${p.url}`;
    const hashKey = p.identityHash ? `${p.source}|hash|${p.identityHash}` : "";
    if (seen.has(urlKey) || (hashKey && seen.has(hashKey))) return false;
    seen.add(urlKey);
    if (hashKey) seen.add(hashKey);
    return true;
  });
}

/** 목록 공고는 본문이 있을 때만 근거로 쓴다. 본문 없는 공고가 본문 있는 원티드 공고를 지우지 않게 한다. */
function isOfficialWithBody(posting: Posting): boolean {
  if (posting.source === "wanted") return false;
  if (posting.discoveryMode === "official-detail") return true;
  return (
    posting.discoveryMode === "official-listing" &&
    Boolean(posting.mainTasks?.trim() || posting.requirements?.trim())
  );
}

function isExpired(posting: Posting, evaluatedAt: Date): boolean {
  const remainingDays = Number(posting.daysUntilClose);
  if (Number.isFinite(remainingDays) && remainingDays < 0) return true;

  const dateOnly = posting.closesAt.match(/^(\d{4}-\d{2}-\d{2})(?:$|T)/)?.[1];
  if (!dateOnly) return false;
  const evaluatedDate = new Intl.DateTimeFormat("en-CA", {
    timeZone: "Asia/Seoul",
    year: "numeric",
    month: "2-digit",
    day: "2-digit",
  }).format(evaluatedAt);
  return dateOnly < evaluatedDate;
}

/** 직접 지원할 수 있고 마감이 지나지 않았는지만 본다. 직무와 고용 형태는 모델이 판단한다. */
export function createPostingEligibilityPolicy(): PostingEligibilityPolicy {
  return {
    evaluate(posting, evaluatedAt = new Date()): PostingEligibilityDecision {
      if (posting.linkType !== "direct_posting") {
        return { eligible: false, rejectionCode: "not_direct_posting" };
      }
      if (!ACTIVE_POSTING_STATUSES.has(posting.postingStatus)) {
        return { eligible: false, rejectionCode: "unverified_status" };
      }
      if (isExpired(posting, evaluatedAt)) {
        return { eligible: false, rejectionCode: "expired_deadline" };
      }
      return { eligible: true };
    },
  };
}

export const activePostingEligibilityPolicy = createPostingEligibilityPolicy();

export interface PostingEligibilityResult {
  eligible: Posting[];
  rejectedCounts: Partial<Record<PostingRejectionCode, number>>;
  rejectedBySource: Map<string, number>;
}

export function filterEligiblePostings(
  posts: Posting[],
  evaluatedAt = new Date(),
  policy: PostingEligibilityPolicy = activePostingEligibilityPolicy,
): PostingEligibilityResult {
  const eligible: Posting[] = [];
  const rejectedCounts: Partial<Record<PostingRejectionCode, number>> = {};
  const rejectedBySource = new Map<string, number>();
  for (const posting of posts) {
    const decision = policy.evaluate(posting, evaluatedAt);
    if (decision.eligible) {
      eligible.push(posting);
      continue;
    }
    if (decision.rejectionCode) {
      rejectedCounts[decision.rejectionCode] =
        (rejectedCounts[decision.rejectionCode] ?? 0) + 1;
    }
    rejectedBySource.set(
      posting.source,
      (rejectedBySource.get(posting.source) ?? 0) + 1,
    );
  }
  return { eligible, rejectedCounts, rejectedBySource };
}

function roleKey(posting: Posting): string {
  const normalize = (value: string) =>
    value.normalize("NFKC").replace(/\s+/g, "").toLowerCase();
  return `${normalize(posting.company)}|${normalize(posting.title)}`;
}

export function keepActiveDirectPostings(posts: Posting[]): Posting[] {
  return filterEligiblePostings(posts).eligible;
}
