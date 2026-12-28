import { readFileSync } from "node:fs";
import { createHash } from "node:crypto";
import {
  readingCandidatePoolSchema,
  type NormalizedReadingSources,
  type ReadingCandidate,
  type ReadingCandidatePool,
  type ReadingCollectionLog,
  type ReadingSource,
} from "./reading_contracts.js";
import { resolveReadingSourceAdapter } from "./source/adapters/index.js";
import {
  DEFAULT_RETRY_DELAYS_MS,
  RETRYABLE_HTTP_STATUSES,
} from "./source/adapters/types.js";
import { canonicalizeReadingUrl, readingContentKey } from "./url_identity.js";

export type {
  ReadingCandidate,
  ReadingCandidatePool,
  ReadingCollectionLog,
} from "./reading_contracts.js";

function sourceName(source: ReadingSource): string {
  return source.title;
}

function candidateId(sourceKey: string, url: string): string {
  return `${sourceKey}:${createHash("sha256").update(url).digest("hex").slice(0, 16)}`;
}

async function collectSource(
  source: ReadingSource,
  cacheDir: string,
  previousContentKeys: Set<string>,
  maxCandidatesPerSource: number,
  cacheTtlHours: number,
  timeoutMs: number,
): Promise<{ candidates: ReadingCandidate[]; log: ReadingCollectionLog }> {
  const adapter = resolveReadingSourceAdapter(source);
  if (!adapter) {
    return {
      candidates: [],
      log: {
        sourceKey: source.key,
        status: "no-public-url",
        candidateCount: 0,
      },
    };
  }
  const failures: string[] = [];
  const collected = await adapter.collect(source, {
    cacheDir,
    cacheTtlHours,
    timeoutMs,
    maxCandidatesPerSource,
    onFailure: (failure) => failures.push(failure),
  });
  const candidatesByContentKey = new Map<string, ReadingCandidate>();
  for (const item of collected) {
    const canonicalUrl = canonicalizeReadingUrl(item.url);
    const contentKey = readingContentKey(canonicalUrl);
    if (candidatesByContentKey.has(contentKey)) continue;
    candidatesByContentKey.set(contentKey, {
      id: candidateId(source.key, canonicalUrl),
      contentKey,
      canonicalUrl,
      sourceKey: source.key,
      sourceName: sourceName(source),
      category: source.category,
      title: item.title,
      url: canonicalUrl,
      published: item.published,
      excerpt: item.excerpt,
      kind: item.kind,
      previouslyRecommended: previousContentKeys.has(contentKey),
    });
  }
  const candidates = [...candidatesByContentKey.values()];
  return {
    candidates,
    log: {
      sourceKey: source.key,
      status:
        candidates.length === 0
          ? "no-articles"
          : adapter.id === "page"
            ? "page-links"
            : "collected",
      candidateCount: candidates.length,
      ...(failures.length === 0 ? {} : { failures }),
    },
  };
}

export async function collectReadingCandidatePool(input: {
  readingSources: NormalizedReadingSources;
  cacheDir: string;
  previousContentKeys?: Set<string>;
  recentStudyTopicKeys?: Set<string>;
  maxCandidatesPerSource: number;
  cacheTtlHours: number;
  timeoutMs: number;
  /** 실패한 소스를 다시 읽기 전에 기다리는 시간. 원소 수가 다시 읽는 횟수다. */
  retryDelaysMs?: number[];
}): Promise<ReadingCandidatePool> {
  const maxCandidatesPerSource = input.maxCandidatesPerSource;
  const collect = (source: ReadingSource) =>
    collectSource(
      source,
      input.cacheDir,
      input.previousContentKeys ?? new Set<string>(),
      maxCandidatesPerSource,
      input.cacheTtlHours,
      input.timeoutMs,
    );
  const { sources } = input.readingSources;
  const results = await Promise.all(sources.map(collect));
  for (const delayMs of input.retryDelaysMs ?? DEFAULT_RETRY_DELAYS_MS) {
    const failed = results.flatMap((result, index) =>
      result.log.failures?.some((failure) =>
        RETRYABLE_HTTP_STATUSES.some((status) =>
          failure.endsWith(`_http_${status}`),
        ),
      )
        ? [index]
        : [],
    );
    if (failed.length === 0) break;
    await new Promise((resolve) => setTimeout(resolve, delayMs));
    await Promise.all(
      failed.map(async (index) => {
        const retried = await collect(sources[index]!);
        // 다시 읽다가 더 나빠지면 앞에서 얻은 후보(묵은 캐시, 채널 페이지)를 버리지 않는다.
        if (
          !retried.log.failures ||
          retried.candidates.length >= results[index]!.candidates.length
        )
          results[index] = retried;
      }),
    );
  }
  const candidatesByContentKey = new Map<string, ReadingCandidate>();
  for (const candidate of results.flatMap((result) => result.candidates)) {
    if (!candidatesByContentKey.has(candidate.contentKey)) {
      candidatesByContentKey.set(candidate.contentKey, candidate);
    }
  }
  return {
    generatedAt: new Date().toISOString(),
    recentStudyTopicKeys: [
      ...(input.recentStudyTopicKeys ?? new Set<string>()),
    ].sort(),
    policy: {
      selection: "llm",
      fixedKeywordsUsed: false,
      sourcePriorityUsed: false,
      maxCandidatesPerSource,
    },
    candidates: [...candidatesByContentKey.values()],
    collectionLog: results.map((result) => result.log),
  };
}

export function loadReadingCandidatePool(path: string): ReadingCandidatePool {
  const raw = JSON.parse(readFileSync(path, "utf8")) as unknown;
  const result = readingCandidatePoolSchema.safeParse(raw);
  if (!result.success) {
    throw new Error(
      `읽을거리 후보 풀 검증 실패:\n- ${formatIssues(result.error.issues).join("\n- ")}`,
    );
  }
  return result.data;
}

function formatIssues(
  issues: { path: PropertyKey[]; message: string }[],
): string[] {
  return issues.map((issue) => {
    const path = issue.path.length > 0 ? `${issue.path.join(".")}: ` : "";
    return `${path}${issue.message}`;
  });
}

export function validateReadingCandidatePool(pool: unknown): string[] {
  const result = readingCandidatePoolSchema.safeParse(pool);
  return result.success ? [] : formatIssues(result.error.issues);
}
