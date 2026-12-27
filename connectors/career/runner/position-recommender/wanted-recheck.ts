import { readFileSync, renameSync, rmSync, writeFileSync } from "node:fs";
import {
  openCareerStore,
  type CareerDatabase,
} from "../lib/career-store/database.ts";
import { careerStoreFailureLine } from "../lib/career-store/errors.ts";
import { CollectionService } from "../lib/career-store/positions/collection-service.ts";
import {
  recheckWantedDetail,
  WANTED_DETAIL_FAILURE_LIMIT,
} from "./live-postings/adapters/wanted.ts";

/** 저장된 활성 원티드 공고를 하루에 다시 보는 기본 건수다. */
export const WANTED_RECHECK_DAILY_LIMIT = 40;

export type WantedRecheckCounts = {
  attempted: number;
  active: number;
  ended: number;
  unknown: number;
  notFound: number;
  failed: number;
  unchecked: number;
};

type PoolFile = {
  wantedListedIdentityHashes?: string[];
  wantedRecheck?: WantedRecheckCounts;
  sourceDiagnostics?: Array<{
    source?: string;
    listComplete?: boolean;
    message?: string;
  }>;
};

type RecheckOptions = {
  poolPath: string;
  db?: CareerDatabase;
  now?: Date;
  dailyLimit?: number;
  recheck?: typeof recheckWantedDetail;
};

function failureReason(error: unknown): string {
  const message =
    careerStoreFailureLine(error) ??
    (error instanceof Error
      ? `${error.name}: ${error.message}`
      : String(error));
  return message.replace(/\s+/g, " ").trim();
}

function replacePoolFile(poolPath: string, pool: PoolFile): void {
  const temporary = `${poolPath}.${crypto.randomUUID()}.tmp`;
  try {
    writeFileSync(temporary, `${JSON.stringify(pool, null, 2)}\n`, {
      flag: "wx",
    });
    renameSync(temporary, poolPath);
  } catch (error) {
    try {
      rmSync(temporary, { force: true });
    } catch {
      // 임시 파일을 지우지 못해도 쓰기나 교체가 실패한 까닭을 남긴다.
    }
    throw error;
  }
}

async function checkDetails(
  options: RecheckOptions,
  listed: string[],
  counts: WantedRecheckCounts,
  warnings: Set<string>,
): Promise<void> {
  const service = new CollectionService(options.db ?? openCareerStore());
  const scope = {
    excludedIdentityHashes: [...new Set(listed)],
    dailyLimit: options.dailyLimit ?? WANTED_RECHECK_DAILY_LIMIT,
  };
  const recheck = options.recheck ?? recheckWantedDetail;
  let streak = 0;
  while (true) {
    const askedAt = (options.now ?? new Date()).toISOString();
    const identity = await service.reserveWantedRecheck(scope, askedAt);
    if (!identity) return;

    counts.attempted++;
    let result: Awaited<ReturnType<typeof recheckWantedDetail>>;
    try {
      result = await recheck(Number(identity.slice("wanted:".length)));
    } catch (error) {
      counts.failed++;
      warnings.add(`네트워크: ${failureReason(error)}`);
      streak++;
      if (streak < WANTED_DETAIL_FAILURE_LIMIT) continue;
      counts.unchecked = await service.countRemainingWantedRechecks(
        scope,
        askedAt,
      );
      return;
    }
    streak = 0;
    counts[result]++;
    if (result === "active" || result === "ended") {
      await service.applyWantedDetailResult(identity, askedAt, result);
    }
  }
}

/** 후보풀의 목록을 다 읽지 못한 경우에만 목록 밖 공고를 다시 본다. */
export async function recheckStoredWanted(
  options: RecheckOptions,
): Promise<WantedRecheckCounts | null> {
  const counts: WantedRecheckCounts = {
    attempted: 0,
    active: 0,
    ended: 0,
    unknown: 0,
    notFound: 0,
    failed: 0,
    unchecked: 0,
  };
  const warnings = new Set<string>();
  try {
    const pool = JSON.parse(readFileSync(options.poolPath, "utf8")) as PoolFile;
    const listed = pool.wantedListedIdentityHashes;
    if (!listed) return null;

    const diagnostic = pool.sourceDiagnostics?.find(
      (item) => item.source === "wanted",
    );
    if (diagnostic?.listComplete !== false || listed.length === 0)
      return counts;

    try {
      await checkDetails(options, listed, counts, warnings);
    } catch (error) {
      warnings.add(`저장소: ${failureReason(error)}`);
    }
    pool.wantedRecheck = counts;
    const summary = Object.entries(counts)
      .map(([name, value]) => `${name}=${value}`)
      .join(" ");
    const notes = warnings.size > 0 ? ` (${[...warnings].join(" / ")})` : "";
    diagnostic.message = [diagnostic.message, `recheck ${summary}${notes}`]
      .filter(Boolean)
      .join(" ");
    try {
      replacePoolFile(options.poolPath, pool);
    } catch (error) {
      warnings.add(`진단 쓰기: ${failureReason(error)}`);
    }
    return counts;
  } catch (error) {
    warnings.add(`후보풀 읽기: ${failureReason(error)}`);
    return null;
  } finally {
    if (warnings.size > 0) {
      console.warn(`원티드 재확인 경고: ${[...warnings].join(" / ")}`);
    }
  }
}
