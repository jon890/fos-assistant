import { mkdirSync, readFileSync, statSync, writeFileSync } from "node:fs";
import { dirname, resolve } from "node:path";
import { postingCandidatePoolSchema } from "./live-postings/contracts.ts";
import type { PositionStore } from "./position-store.ts";
import { createPositionStore } from "./position-store.ts";

type PreparationClient = Pick<
  PositionStore,
  | "saveCollection"
  | "createPositionAnalysisRun"
  | "hasAnalysisPolicy"
  | "getAnalysisPolicy"
>;
type ClientFactory = () => PreparationClient;

export async function preparePositionAnalysis(
  candidatesPath: string,
  companyTierQueueOutputPath: string,
  analysisQueueOutputPath: string,
  candidateContextVersion: string,
  /** 모델이 고른 후보 id 의 순서다. */
  candidateOrder: string[],
  contractVersion = 1,
  companyTierContractVersion = 1,
  createClient: ClientFactory = createPositionStore,
) {
  const resolvedCandidates = resolve(candidatesPath);
  const pool = postingCandidatePoolSchema.parse(
    JSON.parse(readFileSync(resolvedCandidates, "utf8")) as unknown,
  );
  const client = createClient();
  /** 사용자가 정책을 정한 적이 없어 이번 실행이 쓴 기본값이다. 정했으면 `null` 이다. */
  const defaultPolicy = (await client.hasAnalysisPolicy())
    ? null
    : await client.getAnalysisPolicy();
  const preparation = await client.saveCollection(
    {
      schemaVersion: 2,
      analysisContractVersion: contractVersion,
      companyTierContractVersion,
      candidateContextVersion,
      candidateOrder,
      pool,
    },
    `collection:${pool.collectionRunId}`,
  );
  const companyTierQueue = preparation.companyTierQueue;
  const hasCompanyTierQueue = companyTierQueue.companies.length > 0;
  const analysisQueue = hasCompanyTierQueue
    ? undefined
    : await client.createPositionAnalysisRun(
        pool.collectionRunId,
        `analysis-run:${pool.collectionRunId}`,
        candidateOrder,
      );
  const resolvedOutput = resolve(
    hasCompanyTierQueue ? companyTierQueueOutputPath : analysisQueueOutputPath,
  );
  mkdirSync(dirname(resolvedOutput), { recursive: true });
  const serialized = `${JSON.stringify(hasCompanyTierQueue ? companyTierQueue : analysisQueue, null, 2)}\n`;
  writeFileSync(resolvedOutput, serialized, "utf8");
  return {
    passed: true,
    collectionRunId: pool.collectionRunId,
    defaultPolicy,
    companyTierRunId: companyTierQueue.companyTierRunId,
    companyTierQueuedCount: companyTierQueue.companies.length,
    analysisRunId: analysisQueue?.analysisRunId ?? null,
    candidatePoolBytes: statSync(resolvedCandidates).size,
    candidateCount: pool.candidates.length,
    queueBodyBytes: Buffer.byteLength(serialized),
    ...(analysisQueue?.summary ?? preparation.summary),
    output: resolvedOutput,
  };
}
