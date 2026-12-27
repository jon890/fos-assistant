#!/usr/bin/env bun
import { readFileSync } from "node:fs";
import { resolve } from "node:path";
import { z } from "zod";
import { runCli, type CliSpec } from "../lib/cli.ts";
import { CareerStoreError } from "../lib/career-store/errors.ts";
import { canonicalRequestHash } from "../lib/career-store/request-hash.ts";
import {
  analysisFailureSchema,
  analysisQueueResponseSchema,
  analysisUpdateSchema,
} from "../lib/career-store/positions/schema.ts";
import type { StoredRunModel } from "../lib/career-store/positions/run-model.ts";
import type { PositionStore } from "./position-store.ts";
import { createPositionStore } from "./position-store.ts";

export const analysisUpdatesInputSchema = z
  .object({
    schemaVersion: z.literal(2),
    collectionRunId: z.string().min(1),
    analysisRunId: z.string().min(1),
    results: z.array(analysisUpdateSchema).default([]),
    failures: z.array(analysisFailureSchema).default([]),
  })
  .strict();

type AnalysisResultsClient = Pick<PositionStore, "saveAnalysisResults"> & {
  syncAnalysisRunModel?: PositionStore["syncAnalysisRunModel"];
};
type ClientFactory = () => AnalysisResultsClient;

export type AnalysisCommitResult = {
  passed: true;
  idempotencyKey: string;
  analysisRunId: string;
  status: "pending" | "partial" | "completed";
  createdCount: number;
  reusedCount: number;
  failedCount: number;
  remainingCount: number;
  applied: boolean;
  /** 참이면 반영하지 않았다. 호출한 쪽이 결과 틀을 비우고 다시 판단하게 한다. */
  modelChanged?: boolean;
};

function joinIds(ids: string[]): string {
  return ids.length === 0 ? "없음" : ids.join(", ");
}

export async function commitPositionAnalysis(
  queuePath: string,
  inputPath: string,
  createClient: ClientFactory = createPositionStore,
  /** 있으면 반영 전에 실행 줄의 모델과 견준다. 영수증 트랜잭션 밖이다. */
  runModel?: StoredRunModel,
): Promise<AnalysisCommitResult> {
  const queue = analysisQueueResponseSchema.parse(
    JSON.parse(readFileSync(resolve(queuePath), "utf8")) as unknown,
  );
  const client = createClient();
  if (runModel) {
    if (!client.syncAnalysisRunModel) {
      throw new Error("분석 실행의 모델을 맞출 저장 동작이 없습니다.");
    }
    const decision = await client.syncAnalysisRunModel(
      queue.analysisRunId,
      runModel,
    );
    if (decision === "changed") {
      return {
        passed: true,
        modelChanged: true,
        idempotencyKey: "",
        analysisRunId: queue.analysisRunId,
        status: "pending",
        createdCount: 0,
        reusedCount: 0,
        failedCount: 0,
        remainingCount: 0,
        applied: false,
      };
    }
  }
  const updates = analysisUpdatesInputSchema.parse(
    JSON.parse(readFileSync(resolve(inputPath), "utf8")) as unknown,
  );
  if (
    updates.collectionRunId !== queue.collectionRunId ||
    updates.analysisRunId !== queue.analysisRunId
  ) {
    throw new Error("분석 갱신의 실행 ID가 준비 큐와 다릅니다.");
  }
  const open = queue.candidates
    .filter(
      (candidate) =>
        candidate.resultStatus === "pending" ||
        candidate.resultStatus === "failed",
    )
    .map((candidate) => candidate.positionId);
  const submitted = [
    ...updates.results.map((result) => result.positionId),
    ...updates.failures.map((failure) => failure.positionId),
  ];
  const duplicated = [
    ...new Set(
      submitted.filter((id, index) => submitted.indexOf(id) !== index),
    ),
  ];
  if (duplicated.length > 0) {
    throw new Error(
      `분석 결과와 실패 보고에 같은 공고가 함께 있습니다: ${joinIds(duplicated)}`,
    );
  }
  const missing = open.filter((id) => !submitted.includes(id));
  const unexpected = submitted.filter((id) => !open.includes(id));
  if (missing.length > 0 || unexpected.length > 0) {
    throw new Error(
      `큐와 제출 목록이 다릅니다. 빠진 공고: ${joinIds(missing)}, 큐에 없는 공고: ${joinIds(unexpected)}`,
    );
  }
  const body = {
    schemaVersion: 2 as const,
    collectionRunId: queue.collectionRunId,
    results: updates.results,
    failures: updates.failures,
  };
  const idempotencyKey = `analysis-results:${queue.analysisRunId}:${canonicalRequestHash(body).slice(7, 23)}`;
  let result;
  try {
    result = await client.saveAnalysisResults(
      queue.analysisRunId,
      body,
      idempotencyKey,
      runModel,
    );
  } catch (error) {
    if (
      error instanceof CareerStoreError &&
      error.code === "RUN_MODEL_CHANGED"
    ) {
      return {
        passed: true,
        modelChanged: true,
        idempotencyKey: "",
        analysisRunId: queue.analysisRunId,
        status: "pending",
        createdCount: 0,
        reusedCount: 0,
        failedCount: 0,
        remainingCount: 0,
        applied: false,
      };
    }
    throw error;
  }
  return { passed: true, idempotencyKey, ...result };
}

const spec: CliSpec = {
  name: "commit_position_analysis.ts",
  summary:
    "모델 분석 갱신과 분석하지 못한 공고를 Backend에 원자적으로 반영한다.",
  options: {
    "--queue": { value: true, description: "준비 단계 분석 큐 JSON" },
    "--input": { value: true, description: "모델 분석 갱신 JSON" },
  },
};

if (import.meta.main) {
  await runCli(spec, async ({ options }) => {
    const queuePath = options["--queue"];
    const inputPath = options["--input"];
    if (typeof queuePath !== "string" || typeof inputPath !== "string") {
      throw new Error("--queue와 --input이 필요합니다.");
    }
    return commitPositionAnalysis(queuePath, inputPath);
  });
}
