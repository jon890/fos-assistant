#!/usr/bin/env bun
/**
 * 포지션 추천에 사용할 공개 채용공고를 수집한다.
 *
 * Structure:
 * - Source adapters: per-source fetch + source-specific active checks (Wanted, Toss).
 * - Common active validator: enforces the active-snapshot invariant across all sources.
 * - Renderer: sorts and writes the markdown snapshot.
 *
 * Sources:
 * - Wanted public navigation/jobs API + detail API status check.
 * - Toss careers: the career article feed is used only to DISCOVER job-detail CTA
 *   URLs (https://toss.im/career/job-detail?job_id=...). Each job-detail page is
 *   fetched and parsed, and only individual postings with verified JD content +
 *   apply evidence are kept. Career articles themselves are never rendered.
 *
 * 결과는 Zod로 검증한 JSON 후보풀 하나로 저장한다.
 *
 * Usage:
 *   bun collect_live_postings.ts --output <output-json>
 */

import { careerStoreFailureLine } from "../lib/career-store/errors.ts";
import { mkdirSync, writeFileSync } from "node:fs";
import { dirname, resolve } from "node:path";
import type {
  AdapterCollectionResult,
  CollectionDiagnostics,
  Posting,
  CliArgs,
  SourceDiagnostic,
  SourceSelection,
} from "./live-postings/types.ts";
import {
  createPostingEligibilityPolicy,
  dedupe,
  filterEligiblePostings,
} from "./live-postings/validator.ts";
import {
  configuredSourceIds,
  selectAdapters,
} from "./live-postings/adapters/index.ts";
import { SOURCE_ALIASES, SOURCE_IDS } from "./live-postings/contracts.ts";
import { buildPostingCandidatePool } from "./live-postings/candidate_pool.ts";
import {
  DEFAULT_MAX_FAILED_SOURCES,
  judgeCollectionHealth,
} from "./live-postings/collection_health.ts";
import {
  filterExcludedPostings,
  loadPositionExclusions,
  type PositionExclusionsSource,
} from "./feedback/exclusions.ts";

// ---- CLI ----------------------------------------------------------------

export class CliUsageError extends Error {
  constructor(message: string) {
    super(message);
    this.name = "CliUsageError";
  }
}

const KNOWN_SOURCES = new Set<string>([
  ...SOURCE_IDS,
  ...SOURCE_ALIASES,
  "all",
]);

function requireValue(option: string, raw: string | undefined): string {
  if (raw === undefined || raw === "") {
    throw new CliUsageError(`${option} requires a value`);
  }
  return raw;
}

/**
 * `Number` 는 공백을 0, `0x10` 을 16, `2.5` 를 2.5 로 받는다.
 * `parseInt` 는 `many` 를 NaN 으로 받고 그대로 흘린다.
 * 형식을 먼저 확인한 뒤 변환한다.
 */
function requireNonNegativeInteger(
  option: string,
  raw: string | undefined,
): number {
  if (raw === undefined || !/^\d+$/.test(raw)) {
    throw new CliUsageError(
      `${option} ${raw ?? "(없음)"} must be a non-negative integer`,
    );
  }
  return Number(raw);
}

export function parseArgs(argv: string[]): CliArgs {
  let jsonOut: string | undefined;
  let source: SourceSelection = "all";
  let targetRoleOnly = true;
  let wantedLimit = 120;
  let includeTossArticles = false;
  let maxFailedSources: number | undefined;

  for (let i = 0; i < argv.length; i++) {
    const arg = argv[i];
    if (arg === "--out" || arg === "--output" || arg === "--json-output") {
      jsonOut = requireValue(arg, argv[++i]);
    } else if (arg === "--source") {
      const s = requireValue(arg, argv[++i]);
      // 어댑터 목록이 단일 소스다. 여기에 이름을 복제하면 새 소스가 조용히 무시된다.
      if (!KNOWN_SOURCES.has(s)) {
        throw new CliUsageError(
          `--source ${s} is not a known source. known: ${[...KNOWN_SOURCES].sort().join(", ")}`,
        );
      }
      source = s as SourceSelection;
    } else if (arg === "--max-wanted") {
      wantedLimit = requireNonNegativeInteger(arg, argv[++i]);
    } else if (
      arg === "--all-development-roles" ||
      arg === "--no-server-only"
    ) {
      targetRoleOnly = false;
    } else if (arg === "--include-toss-articles") {
      includeTossArticles = true;
    } else if (arg === "--max-failed-sources") {
      maxFailedSources = requireNonNegativeInteger(arg, argv[++i]);
    } else if (arg.startsWith("--")) {
      // 모르는 이름이 조건 없이 기본 동작으로 흐르면 오타가 드러나지 않는다.
      throw new CliUsageError(`${arg} is not a known option`);
    }
  }
  if (!jsonOut) {
    throw new CliUsageError("--output <output-json> is required");
  }
  // 단일 소스 수집에서는 그 소스의 실패가 곧 실행 전체의 실패다.
  const defaultMaxFailed = source === "all" ? DEFAULT_MAX_FAILED_SOURCES : 0;
  return {
    jsonOut,
    source,
    targetRoleOnly,
    wantedLimit,
    includeTossArticles,
    maxFailedSources: maxFailedSources ?? defaultMaxFailed,
  };
}

function isAdapterCollectionResult(
  value: Posting[] | AdapterCollectionResult,
): value is AdapterCollectionResult {
  return !Array.isArray(value);
}

function importedCountsBySource(posts: Posting[]): Map<string, number> {
  const counts = new Map<string, number>();
  for (const post of posts)
    counts.set(post.source, (counts.get(post.source) ?? 0) + 1);
  return counts;
}

export async function collectLivePostings(
  args: CliArgs,
  adapters = selectAdapters(args.source, args.includeTossArticles),
  exclusionsSource?: PositionExclusionsSource,
): Promise<number> {
  const {
    jsonOut,
    source,
    targetRoleOnly,
    wantedLimit,
    includeTossArticles,
    maxFailedSources,
  } = args;
  // 외부 소스를 부르기 전에 읽는다. 저장소를 읽지 못하면 수집을 시작하지 않는다.
  const exclusions = await loadPositionExclusions(exclusionsSource);
  const collected: Posting[] = [];
  const errors: string[] = [];
  const sourceDiagnostics: SourceDiagnostic[] = [];
  let wantedListedIdentityHashes: string[] | undefined;

  for (const adapter of adapters) {
    try {
      const result = await adapter.collect({ targetRoleOnly, wantedLimit });
      if (isAdapterCollectionResult(result)) {
        collected.push(...result.postings);
        sourceDiagnostics.push({ ...result.diagnostics, importedCount: 0 });
        if (result.wantedListedIdentityHashes?.length) {
          wantedListedIdentityHashes = result.wantedListedIdentityHashes;
        }
        errors.push(...(result.errors ?? []));
      } else {
        collected.push(...result);
        sourceDiagnostics.push({
          source: adapter.id,
          status: "ok",
          collectedCount: result.length,
          importedCount: 0,
          skippedCount: 0,
          failedCount: 0,
          discoveryModes: [],
          message:
            adapter.note ?? `${adapter.name}: collected=${result.length}`,
        });
        if (adapter.note) errors.push(adapter.note);
      }
    } catch (e) {
      const message = `${adapter.name}: ${e}`;
      errors.push(message);
      sourceDiagnostics.push({
        source: adapter.id,
        status: "failed",
        collectedCount: 0,
        importedCount: 0,
        skippedCount: 0,
        failedCount: 1,
        discoveryModes: [],
        message,
      });
    }
  }

  const evaluatedAt = new Date();
  const policy = createPostingEligibilityPolicy({ targetRoleOnly });
  const eligibility = filterEligiblePostings(collected, evaluatedAt, policy);
  // 직무 때문에 빠진 공식 공고는 원티드 공고를 지우지 않는다. 마감처럼 지원할 수 없어 빠진 공고는 지운다.
  const officialEvidence = collected.filter(
    (posting) =>
      policy.evaluate(posting, evaluatedAt).rejectionCode !== "not_target_role",
  );
  const personalFilter = filterExcludedPostings(
    dedupe(eligibility.eligible, officialEvidence),
    exclusions,
  );
  const personalExcludedCount = [
    ...personalFilter.rejectedBySource.values(),
  ].reduce((total, count) => total + count, 0);
  const activePosts = personalFilter.eligible;
  const importedCounts = importedCountsBySource(activePosts);
  const normalizedDiagnostics = sourceDiagnostics.map((diagnostic) => ({
    ...diagnostic,
    importedCount: importedCounts.get(diagnostic.source) ?? 0,
    skippedCount:
      diagnostic.skippedCount +
      (eligibility.rejectedBySource.get(diagnostic.source) ?? 0) +
      (personalFilter.rejectedBySource.get(diagnostic.source) ?? 0),
  }));
  const collectedAt = new Date().toISOString();
  const diagnostics = {
    collectionRunId: `position-postings-${collectedAt}`,
    collectedAt,
    requestedSource: source,
    configuredSources: configuredSourceIds(source),
    wantedLimit,
    includeTossArticles,
    sourceDiagnostics: normalizedDiagnostics,
    ...(wantedListedIdentityHashes ? { wantedListedIdentityHashes } : {}),
    errors: [
      ...errors,
      ...Object.entries(eligibility.rejectedCounts).map(
        ([reason, count]) => `lifecycle:${reason}=${count}`,
      ),
    ],
  } satisfies CollectionDiagnostics;
  const { pool, validationErrors } = buildPostingCandidatePool(
    activePosts,
    diagnostics,
    personalExcludedCount,
  );
  mkdirSync(dirname(resolve(jsonOut)), { recursive: true });
  writeFileSync(resolve(jsonOut), `${JSON.stringify(pool, null, 2)}\n`, "utf8");
  console.log(
    `posting candidate pool: ${resolve(jsonOut)} (${pool.candidates.length}건)`,
  );
  if (validationErrors.length > 0) {
    console.error(`WARN posting schema errors: ${validationErrors.join("; ")}`);
  }
  if (errors.length > 0) {
    console.error(`WARN source errors: ${errors.join("; ")}`);
  }
  for (const diagnostic of normalizedDiagnostics) {
    if (diagnostic.listComplete === false) {
      console.error(
        `WARN incomplete listing (${diagnostic.source}): ${diagnostic.message}`,
      );
    }
  }
  // 후보풀은 위에서 이미 썼다. 사람이 실패 실행의 내용을 열어 볼 수 있어야 하기 때문이다.
  // 종료 코드만 실패로 바꿔 크론과 후속 단계가 이 실행을 정상으로 읽지 않게 한다.
  const health = judgeCollectionHealth(
    normalizedDiagnostics,
    maxFailedSources,
    pool.candidates.length,
  );
  for (const warning of health.warnings) {
    console.error(`WARN collection health: ${warning}`);
  }
  if (!health.ok) {
    console.error(`FAIL collection health: ${health.reasons.join(" / ")}`);
    return 1;
  }
  return 0;
}

if (import.meta.main) {
  Promise.resolve()
    .then(() => collectLivePostings(parseArgs(process.argv.slice(2))))
    .then(process.exit)
    .catch((e) => {
      console.error(
        careerStoreFailureLine(e) ??
          (e instanceof Error ? e.message : String(e)),
      );
      process.exit(e instanceof CliUsageError ? 2 : 1);
    });
}
