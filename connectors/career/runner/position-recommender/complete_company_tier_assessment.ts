import { mkdirSync, readFileSync, writeFileSync } from "node:fs";
import { dirname, resolve } from "node:path";
import { canonicalRequestHash } from "../lib/career-store/request-hash.ts";
import type { StoredRunModel } from "../lib/career-store/positions/run-model.ts";
import {
  companyTierQueueFileSchema,
  companyTierUpdatesInputSchema,
} from "./company-tier-analysis/schema.ts";
import type { PositionStore } from "./position-store.ts";
import { createPositionStore } from "./position-store.ts";

type CompanyTierClient = Pick<
  PositionStore,
  | "saveCompanyTierResults"
  | "createPositionAnalysisRun"
  | "recordAnalysisRunModel"
>;
type ClientFactory = () => CompanyTierClient;

function joinKeys(keys: string[]): string {
  return keys.length === 0 ? "없음" : keys.join(", ");
}

export async function completeCompanyTierAssessment(
  queuePath: string,
  inputPath: string,
  analysisQueueOutputPath: string,
  /** 모델이 고른 후보 id 의 순서다. */
  candidateOrder: string[],
  /** 공고 분석 실행을 열 때 실행 줄에 적는다. */
  runModel?: StoredRunModel,
  createClient: ClientFactory = createPositionStore,
) {
  const queue = companyTierQueueFileSchema.parse(
    JSON.parse(readFileSync(resolve(queuePath), "utf8")) as unknown,
  );
  const updates = companyTierUpdatesInputSchema.parse(
    JSON.parse(readFileSync(resolve(inputPath), "utf8")) as unknown,
  );
  if (
    updates.collectionRunId !== queue.collectionRunId ||
    updates.companyTierRunId !== queue.companyTierRunId
  ) {
    throw new Error("회사 tier 갱신의 실행 ID가 준비 큐와 다릅니다.");
  }
  const open = queue.companies.map((company) => company.companyKey);
  const submitted = [
    ...updates.results.map((result) => result.companyKey),
    ...updates.failures.map((failure) => failure.companyKey),
  ];
  const duplicated = [
    ...new Set(
      submitted.filter((key, index) => submitted.indexOf(key) !== index),
    ),
  ];
  if (duplicated.length > 0) {
    throw new Error(
      `평가 결과와 실패 보고에 같은 회사가 함께 있습니다: ${joinKeys(duplicated)}`,
    );
  }
  const missing = open.filter((key) => !submitted.includes(key));
  const unexpected = submitted.filter((key) => !open.includes(key));
  if (missing.length > 0 || unexpected.length > 0) {
    throw new Error(
      `큐와 제출 목록이 다릅니다. 빠진 회사: ${joinKeys(missing)}, 큐에 없는 회사: ${joinKeys(unexpected)}`,
    );
  }
  const body = {
    schemaVersion: 1 as const,
    collectionRunId: queue.collectionRunId,
    results: updates.results,
    failures: updates.failures,
  };
  const idempotencyKey = `company-tier-results:${queue.companyTierRunId}:${canonicalRequestHash(body).slice(7, 23)}`;
  const client = createClient();
  const result = await client.saveCompanyTierResults(
    queue.companyTierRunId,
    body,
    idempotencyKey,
  );

  let analysisRunId: string | null = null;
  let analysisQueueOutput: string | null = null;
  if (result.status === "completed" || result.status === "partial") {
    const analysisQueue = await client.createPositionAnalysisRun(
      queue.collectionRunId,
      `analysis-run:${queue.collectionRunId}`,
      candidateOrder,
      runModel,
    );
    if (runModel) {
      await client.recordAnalysisRunModel(
        analysisQueue.analysisRunId,
        runModel,
      );
    }
    analysisRunId = analysisQueue.analysisRunId;
    const resolvedOutput = resolve(analysisQueueOutputPath);
    mkdirSync(dirname(resolvedOutput), { recursive: true });
    writeFileSync(
      resolvedOutput,
      `${JSON.stringify(analysisQueue, null, 2)}\n`,
      "utf8",
    );
    analysisQueueOutput = resolvedOutput;
  }

  return {
    passed: true,
    companyTierRunId: result.companyTierRunId,
    status: result.status,
    createdCount: result.createdCount,
    reusedCount: result.reusedCount,
    failedCount: result.failedCount,
    remainingCount: result.remainingCount,
    applied: result.applied,
    analysisRunId,
    analysisQueueOutput,
  };
}
