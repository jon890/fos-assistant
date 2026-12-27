import type { ModelTierName } from "./model-tier.ts";
import { isHigherTier } from "./model-tier.ts";

/** 다시 볼 공고 하나. 고르기 전에 단계 비교는 끝나 있다. */
export type RelookCandidate = {
  positionId: string;
  kind: "previous_basis" | "model_upgrade";
  decision: "recommend" | "consider" | "hold";
  fitScore: number;
  analyzedAt: string;
  currentBasisFailures: number;
};

/**
 * 한 실행에서 다시 볼 몫이다.
 * 상한의 4분의 1을 내림하고 적어도 1건이다. 상한 1건은 앞선 세 실행이 모두 새 공고였을 때만 1건이다.
 */
export function relookShare(cap: number, priorNewOnlyRuns: number): number {
  if (cap < 1) return 0;
  if (cap === 1) return priorNewOnlyRuns >= 3 ? 1 : 0;
  return Math.max(1, Math.floor(cap / 4));
}

function bucket(candidate: RelookCandidate): number {
  if (candidate.kind === "model_upgrade") return 2;
  if (candidate.decision === "recommend") return 0;
  if (candidate.decision === "consider") return 1;
  return 3;
}

/**
 * 다시 볼 공고를 고른다.
 *
 * 몫은 `relookShare` 다. 오늘 이미 다시 본 수를 빼 하루 상한을 넘기지 않는다.
 * 새 공고가 몫보다 적으면 빈 자리를 다시 보기가 쓴다. 세 번 실패한 공고는 빼다.
 */
export function selectRelook(
  candidates: readonly RelookCandidate[],
  cap: number,
  newPostingCount: number,
  alreadyRelookedToday: number,
  priorNewOnlyRuns: number,
): RelookCandidate[] {
  if (cap < 1) return [];
  const share = relookShare(cap, priorNewOnlyRuns);
  // 상한 1건이고 앞선 세 실행이 새 공고가 아니면 빈 자리를 다시 보기로 채우지 않는다.
  if (share === 0) return [];
  const dailyRoom = Math.max(0, cap - alreadyRelookedToday);
  const leftover = Math.max(0, cap - newPostingCount);
  const limit = Math.min(dailyRoom, Math.max(share, leftover));
  return candidates
    .filter((candidate) => candidate.currentBasisFailures < 3)
    .filter(
      (candidate) =>
        candidate.kind === "previous_basis" ||
        candidate.decision === "recommend" ||
        candidate.decision === "consider",
    )
    .sort(
      (left, right) =>
        bucket(left) - bucket(right) ||
        left.currentBasisFailures - right.currentBasisFailures ||
        right.fitScore - left.fitScore ||
        left.analyzedAt.localeCompare(right.analyzedAt) ||
        left.positionId.localeCompare(right.positionId),
    )
    .slice(0, limit);
}

/** 새 분석의 단계가 수집 때 고정한 목표 단계 이상인지 본다. 모르면 충분하지 않다. */
export function tierMeetsTarget(
  analyzedTier: string | null | undefined,
  targetTier: string | null | undefined,
): boolean {
  if (!analyzedTier || !targetTier) return false;
  const analyzed = analyzedTier.trim();
  const target = targetTier.trim();
  if (analyzed === "" || target === "") return false;
  return analyzed === target || isHigherTier(analyzed, target);
}

/**
 * 수집 때 고른 다시 보기가 분석 큐에 남을지 본다.
 *
 * 이전 기준은 지금 기준 분석이 하나라도 생기면 빠진다.
 * 모델 상향은 그 뒤에 생긴 줄의 단계가 목표 이상일 때만 빠진다.
 * 목표를 적지 않은 예전 목록은 늦은 줄이 생기면 뺀다.
 */
export function relookStillOpen(
  item: Pick<StoredRelookItem, "kind" | "analyzedAt"> & {
    targetTier?: string | null;
  },
  currentAnalyses: readonly { analyzedAt: string; tier?: string | null }[],
): boolean {
  if (item.kind !== "model_upgrade") return currentAnalyses.length === 0;
  const newer = currentAnalyses.filter(
    (row) => row.analyzedAt > item.analyzedAt,
  );
  const sameInstant = currentAnalyses.filter(
    (row) => row.analyzedAt === item.analyzedAt,
  );
  const arrived = [...newer, ...(sameInstant.length > 1 ? sameInstant : [])];
  if (arrived.length === 0) return true;
  if (!item.targetTier) return false;
  return !arrived.some((row) => tierMeetsTarget(row.tier, item.targetTier));
}

/** 지금 단계가 분석한 단계보다 높을 때만 모델 상향 후보가 된다. */
export function modelUpgradeCandidate(
  currentTier: string | null | undefined,
  analyzedTier: string | null | undefined,
): boolean {
  return isHigherTier(currentTier, analyzedTier);
}

const PREFERENCES_BASIS = "position-preferences:";
const RUN_BASIS = "position-run-basis:";

export type RelookBasis = "position-preferences" | "position-run-basis";

/** 수집에 담긴 공고 판의 분석 한 줄. 분석 시각이 빠른 것부터 온다. */
export type RelookAnalysisRow = {
  positionId: string;
  positionVersionId: string;
  companyKey: string;
  candidateId: string;
  contextVersion: string;
  decision: "recommend" | "consider" | "hold";
  fitScore: number;
  analyzedAt: string;
  analyzedModelTier: string | null;
};

/** 수집 실행에 적어 두는 다시 보기. 고른 뒤의 목표 단계는 `targetTier` 에 고정한다. */
export type StoredRelookItem = {
  positionId: string;
  positionVersionId: string;
  companyKey: string;
  candidateId: string;
  kind: RelookCandidate["kind"];
  decision: RelookCandidate["decision"];
  fitScore: number;
  analyzedAt: string;
  currentBasisFailures: number;
};

export type StoredRelook = {
  basis: RelookBasis;
  items: StoredRelookItem[];
  /** 이 수집의 실행 단계. 모델 상향을 뺄 때 이 값 이상인 분석만 끝난 것으로 본다. */
  targetTier?: string | null;
};

export function parseStoredRelook(body: string | null): StoredRelook | null {
  if (!body) return null;
  try {
    const value = JSON.parse(body) as Partial<StoredRelook>;
    if (
      value.basis !== "position-preferences" &&
      value.basis !== "position-run-basis"
    ) {
      return null;
    }
    if (!Array.isArray(value.items)) return null;
    const stored: StoredRelook = { basis: value.basis, items: value.items };
    if (typeof value.targetTier === "string" || value.targetTier === null) {
      stored.targetTier = value.targetTier;
    }
    return stored;
  } catch {
    return null;
  }
}

export function relookBasisOf(version: string): RelookBasis | null {
  if (version.startsWith(PREFERENCES_BASIS)) return "position-preferences";
  if (version.startsWith(RUN_BASIS)) return "position-run-basis";
  return null;
}

/** 서울 달력 날짜. 다시 본 수를 하루에 모을 때 쓴다. */
export function seoulDate(isoTimestamp: string): string {
  return new Intl.DateTimeFormat("sv-SE", {
    timeZone: "Asia/Seoul",
  }).format(new Date(isoTimestamp));
}

/**
 * 앞선 실행 가운데 다시 보기가 없고 새 공고를 분석한 확정 선호가 몇 번 이어졌는지.
 * 이번만의 기준은 세지 않고 끊지도 않는다.
 * 다시 보기를 골랐거나, 새 공고를 분석하지 않았으면 거기서 끊긴다.
 */
export function priorNewOnlyRunCount(
  runsNewestFirst: readonly {
    basis: string;
    itemCount: number;
    analyzedNew?: boolean;
  }[],
): number {
  let count = 0;
  for (const run of runsNewestFirst) {
    if (run.basis === "position-run-basis") continue;
    if (run.basis !== "position-preferences" || run.itemCount > 0) break;
    if (run.analyzedNew !== true) break;
    count += 1;
  }
  return count;
}

export function relookedCountOnDate(
  runs: readonly { day: string; itemCount: number }[],
  day: string,
): number {
  return runs.reduce(
    (sum, run) => (run.day === day ? sum + run.itemCount : sum),
    0,
  );
}

/**
 * 이번 수집에서 다시 볼 공고와, 새 공고 목록에서 뺄 이전 기준 판을 정한다.
 *
 * 이번만의 기준에는 이전 기준과 다시 보기를 두지 않는다.
 * `newCandidateIds` 는 지금 기준 분석과 본문 부족을 뺀 후보 id 다.
 */
export function buildRelookPlan(input: {
  rows: readonly RelookAnalysisRow[];
  currentContextVersion: string;
  currentTier: string | null;
  failuresByPosition: ReadonlyMap<string, number>;
  cap: number;
  candidateOrder: readonly string[];
  newCandidateIds: ReadonlySet<string>;
  alreadyRelookedToday: number;
  priorNewOnlyRuns: number;
}): { stored: StoredRelook; previousBasisCandidateIds: Set<string> } {
  const basis = relookBasisOf(input.currentContextVersion);
  const empty = {
    stored: {
      basis: basis ?? "position-run-basis",
      items: [] as StoredRelookItem[],
    },
    previousBasisCandidateIds: new Set<string>(),
  };
  if (basis !== "position-preferences") return empty;

  const byVersion = new Map<string, RelookAnalysisRow[]>();
  for (const row of input.rows) {
    const list = byVersion.get(row.positionVersionId) ?? [];
    list.push(row);
    byVersion.set(row.positionVersionId, list);
  }

  const extras = new Map<string, StoredRelookItem>();
  const candidates: RelookCandidate[] = [];
  const previousBasisCandidateIds = new Set<string>();
  for (const rows of byVersion.values()) {
    const current = last(
      rows.filter((row) => row.contextVersion === input.currentContextVersion),
    );
    const previous = last(
      rows.filter(
        (row) =>
          row.contextVersion !== input.currentContextVersion &&
          row.contextVersion.startsWith(PREFERENCES_BASIS),
      ),
    );
    if (!current && previous) previousBasisCandidateIds.add(previous.candidateId);
    const source = current ?? previous;
    if (!source) continue;
    const kind = current ? "model_upgrade" : "previous_basis";
    if (
      kind === "model_upgrade" &&
      !modelUpgradeCandidate(input.currentTier, source.analyzedModelTier)
    ) {
      continue;
    }
    const failures = input.failuresByPosition.get(source.positionId) ?? 0;
    const candidate: RelookCandidate = {
      positionId: source.positionId,
      kind,
      decision: source.decision,
      fitScore: source.fitScore,
      analyzedAt: source.analyzedAt,
      currentBasisFailures: failures,
    };
    candidates.push(candidate);
    extras.set(source.positionId, {
      positionId: source.positionId,
      positionVersionId: source.positionVersionId,
      companyKey: source.companyKey,
      candidateId: source.candidateId,
      kind,
      decision: source.decision,
      fitScore: source.fitScore,
      analyzedAt: source.analyzedAt,
      currentBasisFailures: failures,
    });
  }

  const newPostingCount = Math.min(
    input.cap,
    input.candidateOrder.filter(
      (id) =>
        input.newCandidateIds.has(id) && !previousBasisCandidateIds.has(id),
    ).length,
  );
  const picked = selectRelook(
    candidates,
    input.cap,
    newPostingCount,
    input.alreadyRelookedToday,
    input.priorNewOnlyRuns,
  );
  return {
    stored: {
      basis: "position-preferences",
      targetTier: input.currentTier,
      items: picked.flatMap((candidate) => {
        const item = extras.get(candidate.positionId);
        return item ? [item] : [];
      }),
    },
    previousBasisCandidateIds,
  };
}

function last<T>(rows: readonly T[]): T | undefined {
  return rows.at(-1);
}

export type { ModelTierName };
