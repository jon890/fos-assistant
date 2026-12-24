#!/usr/bin/env bun
import { mkdirSync, readFileSync, statSync, writeFileSync } from "node:fs";
import { dirname, resolve } from "node:path";
import { runCli, type CliSpec } from "../lib/cli.ts";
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
  /** 모델이 고른 후보 id 의 순서다. 고르지 않는 실행이면 `undefined` 다. */
  candidateOrder: string[] | undefined,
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
      ...(candidateOrder ? { candidateOrder } : {}),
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

const spec: CliSpec = {
  name: "prepare_position_analysis.ts",
  summary: "후보풀을 Backend에 저장하고 제한된 분석 큐를 만든다.",
  options: {
    "--candidates": { value: true, description: "수집 후보풀 JSON" },
    "--company-tier-queue-output": {
      value: true,
      description: "회사 tier 큐가 있을 때 남길 JSON 출력",
    },
    "--analysis-queue-output": {
      value: true,
      description: "회사 tier 큐가 비었을 때 남길 분석 큐 JSON 출력",
    },
    "--candidate-context-version": {
      value: true,
      description: "이번 실행의 기준 버전(candidate-context.json 의 값)",
    },
    "--contract-version": {
      value: true,
      description: "분석 계약 버전",
      pattern: /^\d+$/,
      fallback: "1",
    },
    "--company-tier-contract-version": {
      value: true,
      description: "회사 tier 평가 계약 버전",
      pattern: /^\d+$/,
      fallback: "1",
    },
  },
};

if (import.meta.main) {
  await runCli(spec, async ({ options }) => {
    const candidatesPath = options["--candidates"];
    const companyTierQueueOutputPath = options["--company-tier-queue-output"];
    const analysisQueueOutputPath = options["--analysis-queue-output"];
    const candidateContextVersion = options["--candidate-context-version"];
    if (
      typeof candidatesPath !== "string" ||
      typeof companyTierQueueOutputPath !== "string" ||
      typeof analysisQueueOutputPath !== "string" ||
      typeof candidateContextVersion !== "string"
    ) {
      throw new Error(
        "--candidates, --company-tier-queue-output, --analysis-queue-output과 --candidate-context-version이 필요합니다.",
      );
    }
    return preparePositionAnalysis(
      candidatesPath,
      companyTierQueueOutputPath,
      analysisQueueOutputPath,
      candidateContextVersion,
      undefined,
      Number(options["--contract-version"]),
      Number(options["--company-tier-contract-version"]),
    );
  });
}
