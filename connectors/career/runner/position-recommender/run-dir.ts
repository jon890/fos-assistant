import { lstatSync, readFileSync, realpathSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { basename, dirname, resolve } from "node:path";
import { analysisQueueResponseSchema } from "../lib/career-store/positions/schema.ts";
import {
  companyTierQueueFileSchema,
  companyTierUpdatesInputSchema,
} from "./company-tier-analysis/schema.ts";
import { analysisUpdatesInputSchema } from "./commit_position_analysis.ts";

export const RUN_DIR_FILE_NAMES = {
  postingCandidates: "posting-candidates.json",
  postingList: "posting-list.txt",
  postingOrder: "posting-order.json",
  companyTierQueue: "company-tier-queue.json",
  companyEvidence: "company-evidence.json",
  analysisQueue: "analysis-queue.json",
  companyTierUpdates: "company-tier-updates.json",
  analysisUpdates: "analysis-updates.json",
  recommendation: "recommendation.json",
  report: "index.html",
  candidateContext: "candidate-context.json",
} as const;

export function resolveRunDirectory(runDirectory: string): string {
  return resolve(runDirectory);
}

/**
 * 정리할 실행 폴더를 확인한다. 시스템 임시 폴더나 작업 폴더 `runs/` 의 직접 자식만 받는다.
 * 실행 폴더는 작업 폴더 `runs/` 아래에 만들고, 임시 폴더는 옛 실행과 테스트를 위해 계속 받는다.
 */
export function validatePositionCleanupDirectory(
  directory: string,
  workspaceRoot?: string,
): string {
  const prefix = "position-recommendation-";
  const message = `정리 경로는 작업 폴더 runs/ 나 시스템 임시 디렉터리의 직접 자식인 ${prefix}* 디렉터리여야 하며 symlink는 허용하지 않습니다.`;
  try {
    if (!directory.trim()) throw new Error(message);
    const path = resolve(directory);
    const stat = lstatSync(path);
    const realPath = realpathSync(path);
    const parents = [
      tmpdir(),
      ...(workspaceRoot ? [resolve(workspaceRoot, "runs")] : []),
    ].flatMap((parent) => {
      try {
        return [realpathSync(parent)];
      } catch {
        return [];
      }
    });
    if (
      stat.isSymbolicLink() ||
      !stat.isDirectory() ||
      !parents.includes(dirname(realPath)) ||
      !basename(realPath).startsWith(prefix)
    ) {
      throw new Error(message);
    }
    return realPath;
  } catch {
    throw new Error(message);
  }
}

export function runDirectoryPaths(runDirectory: string) {
  const directory = resolveRunDirectory(runDirectory);
  return {
    directory,
    postingCandidates: resolve(directory, RUN_DIR_FILE_NAMES.postingCandidates),
    postingList: resolve(directory, RUN_DIR_FILE_NAMES.postingList),
    postingOrder: resolve(directory, RUN_DIR_FILE_NAMES.postingOrder),
    companyTierQueue: resolve(directory, RUN_DIR_FILE_NAMES.companyTierQueue),
    companyEvidence: resolve(directory, RUN_DIR_FILE_NAMES.companyEvidence),
    analysisQueue: resolve(directory, RUN_DIR_FILE_NAMES.analysisQueue),
    companyTierUpdates: resolve(
      directory,
      RUN_DIR_FILE_NAMES.companyTierUpdates,
    ),
    analysisUpdates: resolve(directory, RUN_DIR_FILE_NAMES.analysisUpdates),
    recommendation: resolve(directory, RUN_DIR_FILE_NAMES.recommendation),
    report: resolve(directory, RUN_DIR_FILE_NAMES.report),
    candidateContext: resolve(directory, RUN_DIR_FILE_NAMES.candidateContext),
  };
}

export type RunDirectoryPaths = ReturnType<typeof runDirectoryPaths>;

function readJson(path: string): unknown {
  return JSON.parse(readFileSync(path, "utf8")) as unknown;
}

function writeJson(path: string, value: unknown): void {
  writeFileSync(path, `${JSON.stringify(value, null, 2)}\n`, "utf8");
}

/** 회사 판정 큐의 실행 ID를 보존한 빈 결과 틀을 만들고 대상 회사 수를 돌려준다. */
export function writeCompanyTierUpdatesTemplate(
  paths: RunDirectoryPaths,
): number {
  const queue = companyTierQueueFileSchema.parse(
    readJson(paths.companyTierQueue),
  );
  const template = companyTierUpdatesInputSchema.parse({
    schemaVersion: 1,
    collectionRunId: queue.collectionRunId,
    companyTierRunId: queue.companyTierRunId,
    results: [],
    failures: [],
  });
  writeJson(paths.companyTierUpdates, template);
  return queue.companies.length;
}

/** 공고 분석 큐의 실행 ID를 보존한 빈 결과 틀을 만들고 처리할 공고 수를 돌려준다. */
export function writeAnalysisUpdatesTemplate(paths: RunDirectoryPaths): number {
  const queue = analysisQueueResponseSchema.parse(
    readJson(paths.analysisQueue),
  );
  const template = analysisUpdatesInputSchema.parse({
    schemaVersion: 2,
    collectionRunId: queue.collectionRunId,
    analysisRunId: queue.analysisRunId,
    results: [],
    failures: [],
  });
  writeJson(paths.analysisUpdates, template);
  return queue.candidates.filter(
    (candidate) =>
      candidate.resultStatus === "pending" ||
      candidate.resultStatus === "failed",
  ).length;
}
