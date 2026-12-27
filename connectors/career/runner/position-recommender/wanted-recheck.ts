import { readFileSync, writeFileSync } from "node:fs";
import type { CareerDatabase } from "../lib/career-store/database.ts";
import { CollectionService } from "../lib/career-store/positions/collection-service.ts";
import { formatSeoulIsoDate } from "../lib/date-format.ts";
import {
  recheckWantedDetails,
  type WantedRecheckVerdicts,
} from "./live-postings/adapters/wanted.ts";

/** 저장된 활성 원티드 공고를 하루에 다시 보는 기본 건수다. */
export const WANTED_RECHECK_DAILY_LIMIT = 40;

const WANTED_IDENTITY = /^wanted:(\d+)$/;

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

/**
 * 후보풀을 쓴 뒤, 이번 목록에 없는 저장 공고의 상세를 하루 상한만큼 확인한다.
 * 어댑터는 저장소를 읽지 않는다. 고르기와 반영은 저장소가 한다.
 * 목록에서 close 로 확인한 공고는 저장 단계가 내리고, 이 횟수를 쓰지 않는다.
 */
export async function recheckStoredWanted(options: {
  poolPath: string;
  db: CareerDatabase;
  now?: Date;
  dailyLimit?: number;
  recheck?: (pids: number[]) => Promise<WantedRecheckVerdicts>;
}): Promise<WantedRecheckCounts | null> {
  const pool = JSON.parse(readFileSync(options.poolPath, "utf8")) as PoolFile;
  const listed = pool.wantedListedIdentityHashes;
  if (!listed) return null;

  const diagnostic = pool.sourceDiagnostics?.find(
    (item) => item.source === "wanted",
  );
  const incomplete = diagnostic?.listComplete === false && listed.length > 0;
  const now = options.now ?? new Date();
  const day = formatSeoulIsoDate(now.toISOString());
  const service = new CollectionService(options.db);
  const plan = incomplete
    ? await service.planWantedRecheck({
        day,
        excludedIdentityHashes: listed,
        dailyLimit: options.dailyLimit ?? WANTED_RECHECK_DAILY_LIMIT,
      })
    : [];

  const pids: number[] = [];
  const identityByPid = new Map<number, string>();
  for (const identity of plan) {
    const match = WANTED_IDENTITY.exec(identity);
    if (!match) continue;
    const pid = Number(match[1]);
    pids.push(pid);
    identityByPid.set(pid, identity);
  }
  const checked =
    pids.length === 0
      ? {
          active: [],
          ended: [],
          unknown: [],
          notFound: [],
          failed: [],
          unchecked: [],
        }
      : await (options.recheck ?? recheckWantedDetails)(pids);
  const identityOf = (pid: number) => identityByPid.get(pid) ?? `wanted:${pid}`;
  const counts: WantedRecheckCounts = {
    attempted: pids.length - checked.unchecked.length,
    active: checked.active.length,
    ended: checked.ended.length,
    unknown: checked.unknown.length,
    notFound: checked.notFound.length,
    failed: checked.failed.length,
    unchecked: checked.unchecked.length,
  };
  const asked = [
    ...checked.active,
    ...checked.ended,
    ...checked.unknown,
    ...checked.notFound,
    ...checked.failed,
  ].map(identityOf);
  const ended = checked.ended.map(identityOf);
  const active = checked.active.map(identityOf);
  if (asked.length > 0 || counts.attempted > 0) {
    await service.applyWantedDetailResults({
      day,
      endedIdentityHashes: ended,
      activeIdentityHashes: active,
      askedIdentityHashes: asked,
      attempted: counts.attempted,
      confirmedAt: now.toISOString(),
    });
  }
  if (!incomplete) return counts;

  pool.wantedRecheck = counts;
  if (diagnostic && typeof diagnostic.message === "string") {
    diagnostic.message = `${diagnostic.message} recheck attempted=${counts.attempted} active=${counts.active} ended=${counts.ended} unknown=${counts.unknown} notFound=${counts.notFound} failed=${counts.failed} unchecked=${counts.unchecked}`;
  }
  writeFileSync(options.poolPath, `${JSON.stringify(pool, null, 2)}\n`, "utf8");
  return counts;
}
