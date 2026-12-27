import { createHash } from "node:crypto";
import { collectReadingCandidatePool } from "../study-topic-recommender/reading_candidate_pool.ts";
import { normalizeReadingSources } from "../study-topic-recommender/reading_sources.ts";
import type { InterviewSource } from "../lib/career-store/interview/source-schema.ts";
import {
  interviewSourceCandidatePoolSchema,
  type InterviewSourceCandidate,
  type InterviewSourceCandidatePool,
} from "./contracts.ts";

function candidateId(sourceKey: string, url: string): string {
  return `${sourceKey}:${createHash("sha256").update(url).digest("hex").slice(0, 16)}`;
}

function staticCandidate(source: InterviewSource): InterviewSourceCandidate {
  return {
    id: candidateId(source.sourceKey, source.url),
    sourceKey: source.sourceKey,
    sourceTitle: source.title,
    sourceClass: source.sourceClass,
    usages: source.usages,
    topics: source.topics,
    title: source.title,
    url: source.url,
    published: "",
    kind: "source-root",
  };
}

function buildStaticInterviewCandidates(
  sources: readonly InterviewSource[],
): InterviewSourceCandidate[] {
  return sources
    .filter((source) => source.adapter === "static")
    .map(staticCandidate);
}

function toReadingCategory(source: InterviewSource) {
  if (source.sourceClass === "conference-talk") return "video" as const;
  if (source.sourceClass === "official-reference") return "ai" as const;
  return "techBlog" as const;
}

export async function collectInterviewSourceCandidatePool(input: {
  /** 켜진 출처만 넘긴다. */
  sources: readonly InterviewSource[];
  cacheDir: string;
  maxCandidatesPerSource?: number;
  cacheTtlHours?: number;
  timeoutMs?: number;
}): Promise<InterviewSourceCandidatePool> {
  const { sources } = input;
  const dynamicSources = sources.filter(
    (source) => source.adapter !== "static",
  );
  const sourceByKey = new Map(
    sources.map((source) => [source.sourceKey, source]),
  );
  const maxCandidatesPerSource = input.maxCandidatesPerSource ?? 24;

  const readingSources = normalizeReadingSources(
    dynamicSources.map((source) => ({
      key: source.sourceKey,
      title: source.title,
      category: toReadingCategory(source),
      url: source.url,
      feedUrl: source.feedUrl ?? undefined,
      adapter: source.adapter === "static" ? undefined : source.adapter,
      enabled: true,
    })),
  );

  const dynamicPool = await collectReadingCandidatePool({
    readingSources,
    cacheDir: input.cacheDir,
    maxCandidatesPerSource,
    cacheTtlHours: input.cacheTtlHours ?? 12,
    timeoutMs: input.timeoutMs ?? 8_000,
  });

  const dynamicCandidates = dynamicPool.candidates.map(
    (candidate): InterviewSourceCandidate => {
      const source = sourceByKey.get(candidate.sourceKey);
      if (!source)
        throw new Error(
          `수집 결과의 출처를 찾을 수 없다: ${candidate.sourceKey}`,
        );
      return {
        id: candidate.id,
        sourceKey: source.sourceKey,
        sourceTitle: source.title,
        sourceClass: source.sourceClass,
        usages: source.usages,
        topics: source.topics,
        title: candidate.title,
        url: candidate.url,
        published: candidate.published,
        excerpt: candidate.excerpt,
        kind: candidate.kind.includes("video") ? "video" : "article",
      };
    },
  );

  const staticCandidates = buildStaticInterviewCandidates(sources);
  const pool: InterviewSourceCandidatePool = {
    generatedAt: new Date().toISOString(),
    policy: {
      selection: "llm",
      discoverySourcesAreAnswerAuthority: false,
      maxCandidatesPerSource,
    },
    candidates: [...dynamicCandidates, ...staticCandidates],
    collectionLog: [
      ...dynamicPool.collectionLog.map((entry) => ({
        sourceKey: entry.sourceKey,
        status:
          entry.candidateCount > 0
            ? ("collected" as const)
            : ("no-candidates" as const),
        candidateCount: entry.candidateCount,
      })),
      ...staticCandidates.map((candidate) => ({
        sourceKey: candidate.sourceKey,
        status: "source-root" as const,
        candidateCount: 1,
      })),
    ],
  };

  return interviewSourceCandidatePoolSchema.parse(pool);
}
