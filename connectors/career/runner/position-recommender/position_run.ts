#!/usr/bin/env bun
import type { PostingCandidate } from "../lib/career-store/positions/posting-candidate.ts";
import {
  copyFileSync,
  existsSync,
  mkdirSync,
  mkdtempSync,
  readFileSync,
  rmSync,
  writeFileSync,
} from "node:fs";
import { basename, join, resolve } from "node:path";
import { z } from "zod";
import { analysisQueueResponseSchema } from "../lib/career-store/positions/schema.ts";
import { DEFAULT_MAX_FAILED_SOURCES } from "./live-postings/collection_health.ts";
import { collectLivePostings } from "./collect_live_postings.ts";
import { preparePositionAnalysis } from "./prepare_position_analysis.ts";
import { completeCompanyTierAssessment } from "./complete_company_tier_assessment.ts";
import { collectEvidenceForRun } from "./collect_company_evidence.ts";
import {
  analysisUpdatesInputSchema,
  commitPositionAnalysis,
} from "./commit_position_analysis.ts";
import {
  parseRunModel,
  resolveRunModel,
  type StoredRunModel,
} from "../lib/career-store/positions/run-model.ts";
import { companyTierUpdatesInputSchema } from "./company-tier-analysis/schema.ts";
import { finalizeRecommendation } from "./finalize_position_recommendation.ts";
import { checkExclusions } from "./check_exclusions.ts";
import { createPositionStore } from "./position-store.ts";
import { resolveCareerStoreRoot } from "../lib/career-store/database.ts";
import { careerStoreFailureLine } from "../lib/career-store/errors.ts";
import { formatSeoulIsoDate } from "../lib/date-format.ts";
import { recheckStoredWanted } from "./wanted-recheck.ts";
import {
  prepareCandidateContext,
  type CandidateContextInputs,
  type CandidateContextSummary,
} from "./candidate-context.ts";
import { withPeriodicGc } from "./memory-relief.ts";
import {
  isPositionSettingsCommand,
  POSITION_SETTINGS_HELP,
  PositionSettingsUsageError,
  runPositionSettingsCommand,
} from "./position_settings.ts";
import {
  runDirectoryPaths,
  validatePositionCleanupDirectory,
  writeAnalysisUpdatesTemplate,
  writeCompanyTierUpdatesTemplate,
  type RunDirectoryPaths,
} from "./run-dir.ts";
import {
  readPostingOrder,
  removePostingOrder,
  writePostingOrderTemplate,
} from "./posting-order.ts";

const COMMANDS = [
  "collect",
  "prepare",
  "commit-company-tiers",
  "commit-analyses",
  "finalize",
  "cleanup",
  "schema",
] as const;
type PositionRunCommand = (typeof COMMANDS)[number];

/**
 * 모델이 채우는 결과 파일의 입력 계약이다. 실행기 번들만 받은 환경에는 스키마 소스가 없어
 * `schema` 하위 명령이 이 계약을 JSON Schema 로 내보낸다.
 */
const RESULT_SCHEMAS = {
  "company-tiers": companyTierUpdatesInputSchema,
  analyses: analysisUpdatesInputSchema,
} as const;
type ResultSchemaName = keyof typeof RESULT_SCHEMAS;

export function resultFileJsonSchema(name: ResultSchemaName): unknown {
  return z.toJSONSchema(RESULT_SCHEMAS[name], { io: "input" });
}

export type EvidenceCollectionSummary = {
  companyCount: number;
  evidenceCount: number;
  failedCollectorCount: number;
  /** 실패한 수집기의 진단 코드와 그 진단이 난 회사 수다. 외부 오류 원문은 넣지 않는다. */
  failedCollectors?: Array<{ diagnostic: string; companyCount: number }>;
};

type PreparationResult = Awaited<ReturnType<typeof preparePositionAnalysis>>;
type CompanyTierResult = Awaited<
  ReturnType<typeof completeCompanyTierAssessment>
>;
type AnalysisResult = Awaited<ReturnType<typeof commitPositionAnalysis>>;
type FinalizationResult = Awaited<ReturnType<typeof finalizeRecommendation>>;
type AnalysisCommitClient = Pick<
  ReturnType<typeof createPositionStore>,
  "saveAnalysisResults" | "getRun"
>;

export type PositionRunOperations = {
  /** 이번 명령에 준 기준과 지원 이력을 실행 디렉터리에 옮긴다. 준 파일을 읽지 못하면 던진다. */
  prepareCandidateContext(
    paths: RunDirectoryPaths,
    inputs: CandidateContextInputs,
  ): Promise<CandidateContextSummary>;
  collect(paths: RunDirectoryPaths): Promise<number>;
  /** 이번 기준으로 새로 분석할 수 있는 공고의 후보 id 를 고른다. 없으면 모든 공고를 목록에 둔다. */
  listAnalyzable?(
    postings: PostingCandidate[],
    candidateContextVersion: string,
  ): Promise<string[]>;
  prepare(
    paths: RunDirectoryPaths,
    candidateContextVersion: string,
    runModel?: StoredRunModel,
  ): Promise<PreparationResult>;
  collectEvidence?(
    paths: RunDirectoryPaths,
  ): Promise<EvidenceCollectionSummary>;
  commitCompanyTiers(
    paths: RunDirectoryPaths,
    runModel?: StoredRunModel,
  ): Promise<CompanyTierResult>;
  commitAnalyses(
    paths: RunDirectoryPaths,
    runModel?: StoredRunModel,
  ): Promise<AnalysisResult>;
  finalize(
    paths: RunDirectoryPaths,
    analysisRunId: string,
    preferencesMissing?: boolean,
  ): Promise<FinalizationResult>;
  /** 완성한 리포트를 작업 폴더 `reports/` 에 날짜가 든 이름으로 남기고 그 경로를 돌려준다. */
  saveReport?(paths: RunDirectoryPaths): string;
};

export type PositionRunOptions = {
  operations?: PositionRunOperations;
  createRunDirectory?: () => string;
  writeLine?: (line: string) => void;
  /** 실패 이유를 내는 곳이다. 기본은 표준 오류다. 스킬이 실패를 표준 오류 첫 줄로 전하기 때문이다. */
  writeError?: (line: string) => void;
};

export class PositionRunUsageError extends Error {}

const HELP = `position_run.ts

포지션 추천 일일 실행을 실행 디렉터리 하나로 이어 간다.

Usage:
  position_run.ts collect [--run <RUN_DIR>] [--preferences <파일> --preferences-fingerprint <지문> | --run-basis <파일>] [--application-state <파일>]
  position_run.ts prepare --run <RUN_DIR> --run-model <값>
  position_run.ts commit-company-tiers --run <RUN_DIR> --run-model <값>
  position_run.ts commit-analyses --run <RUN_DIR> --run-model <값>
  position_run.ts finalize --run <RUN_DIR> [--preferences-missing]
  position_run.ts cleanup --run <RUN_DIR>
  position_run.ts schema <company-tiers|analyses>
${POSITION_SETTINGS_HELP}
  position_run.ts check-exclusions --input <JSON>

Commands:
  collect                 공고를 수집하고 볼 공고를 고를 목록을 만든다
  prepare                 모델이 고른 공고 순서로 회사 판정 큐나 분석 큐를 만든다
  commit-company-tiers    회사 판정을 반영하고 공고 분석 큐를 만든다
  commit-analyses         공고 분석을 반영한다
  finalize                추천 JSON과 HTML을 만든다
  cleanup                 검증과 전달이 끝난 임시 실행 디렉터리를 정리한다
  schema                  회사 판정이나 공고 분석 결과 파일의 JSON Schema 를 출력한다
  configure-policy        분석 정책을 저장한다. 정한 적이 없으면 기본값으로 돌고 저장하지 않는다
  configure-companies     회사별 tier 와 제외 여부를 저장한다
  exclusions              개인 공고 제외 규칙을 읽거나(get) 목록 전체를 바꾼다(put)
  check-exclusions        찾은 공고가 개인 제외 규칙과 제외 회사에 걸리는지 판정한다. 입력은 { "postings": [{ url, company, title, source?, identityHash? }] }

데이터는 CAREER_WORKSPACE_ROOT(없으면 /workspace/career) 아래 state/career.sqlite 에 있다.

Options:
  --run <RUN_DIR>             실행별 파일을 둘 디렉터리
  --run-model <값>            prepare, commit-company-tiers, commit-analyses 에 적는다. 비었거나 바꾸지 않은 값이면 기록 없음으로 저장한다
  --preferences <파일>        확정된 선호의 글. 이번에 바꾼 조건이 없을 때 쓴다
  --preferences-fingerprint <지문>  확정된 선호 문서의 지문. 문서가 여럿이면 되풀이한다
  --run-basis <파일>          이번에 따를 기준 전체의 글. --preferences 와 함께 쓰지 않는다
  --application-state <파일>  지원 이력의 글
  --preferences-missing       저장한 역할 선호가 없다. finalize 만 받는다
  --help                      이 도움말을 보여준다

collect 는 작업 폴더 inputs/ 아래 position-* 폴더의 보통 파일만 받고, 실행 디렉터리에 옮긴 뒤 그 폴더를 지운다.
파일 없이 --run 만 주면 그 실행 디렉터리에 남은 기준과 지원 이력을 다시 쓴다. 파일을 하나라도 주면 모두 새로 받은 것으로 바꾼다.`;

/** `collect` 만 받는 파일 인자다. */
const INPUT_OPTIONS = {
  "--preferences": "preferences",
  "--run-basis": "runBasis",
  "--application-state": "applicationState",
} as const satisfies Record<string, keyof CandidateContextInputs>;

export function positionRunHelp(): string {
  return HELP;
}

function parsePositionRunArgs(argv: string[]): {
  command: PositionRunCommand | "help";
  runDirectory?: string;
  schemaName?: ResultSchemaName;
  inputs?: CandidateContextInputs;
  runModelArgument?: string;
  preferencesMissing?: boolean;
} {
  if (argv.length === 0)
    throw new PositionRunUsageError("하위 명령이 필요합니다.");
  if (argv.includes("--help")) return { command: "help" };

  const command = argv[0];
  if (!COMMANDS.includes(command as PositionRunCommand)) {
    throw new PositionRunUsageError(`모르는 하위 명령입니다: ${command}`);
  }
  if (command === "schema") {
    const name = argv[1];
    if (argv.length !== 2 || !Object.hasOwn(RESULT_SCHEMAS, name)) {
      throw new PositionRunUsageError(
        `schema에는 ${Object.keys(RESULT_SCHEMAS).join(" 또는 ")} 하나가 필요합니다.`,
      );
    }
    return { command: "schema", schemaName: name as ResultSchemaName };
  }

  let runDirectory: string | undefined;
  let runModelArgument: string | undefined;
  let preferencesMissing = false;
  const inputs: CandidateContextInputs = {};
  for (let index = 1; index < argv.length; index++) {
    const argument = argv[index]!;
    if (command === "collect" && argument === "--preferences-fingerprint") {
      const value = argv[++index];
      if (!value?.trim() || value.startsWith("--")) {
        throw new PositionRunUsageError(
          "--preferences-fingerprint에 지문이 필요합니다.",
        );
      }
      inputs.preferenceFingerprints = [
        ...(inputs.preferenceFingerprints ?? []),
        value,
      ];
      continue;
    }
    if (command === "finalize" && argument === "--preferences-missing") {
      if (preferencesMissing) {
        throw new PositionRunUsageError(
          "--preferences-missing은 한 번만 지정할 수 있습니다.",
        );
      }
      preferencesMissing = true;
      continue;
    }
    if (command === "collect" && Object.hasOwn(INPUT_OPTIONS, argument)) {
      const name = INPUT_OPTIONS[argument as keyof typeof INPUT_OPTIONS];
      if (inputs[name] !== undefined) {
        throw new PositionRunUsageError(
          `${argument}은 한 번만 지정할 수 있습니다.`,
        );
      }
      const file = argv[++index];
      if (!file?.trim() || file.startsWith("--")) {
        throw new PositionRunUsageError(
          `${argument}에 파일 경로가 필요합니다.`,
        );
      }
      inputs[name] = file;
      continue;
    }
    if (
      (command === "prepare" ||
        command === "commit-company-tiers" ||
        command === "commit-analyses") &&
      argument === "--run-model"
    ) {
      if (runModelArgument !== undefined) {
        throw new PositionRunUsageError(
          "--run-model은 한 번만 지정할 수 있습니다.",
        );
      }
      const value = argv[++index];
      if (value === undefined || value.startsWith("--")) {
        throw new PositionRunUsageError("--run-model 값이 필요합니다.");
      }
      runModelArgument = value;
      continue;
    }
    if (argument !== "--run") {
      throw new PositionRunUsageError(`모르는 옵션입니다: ${argument}`);
    }
    if (runDirectory !== undefined) {
      throw new PositionRunUsageError("--run은 한 번만 지정할 수 있습니다.");
    }
    const value = argv[++index];
    if (value === undefined || value.startsWith("--")) {
      throw new PositionRunUsageError("--run에 RUN_DIR 값이 필요합니다.");
    }
    runDirectory = value;
  }

  if (command !== "collect" && runDirectory === undefined) {
    throw new PositionRunUsageError(
      `${command}에는 --run <RUN_DIR>이 필요합니다.`,
    );
  }
  if (
    (command === "prepare" ||
      command === "commit-company-tiers" ||
      command === "commit-analyses") &&
    runModelArgument === undefined
  ) {
    throw new PositionRunUsageError("--run-model 값이 필요합니다.");
  }
  if (inputs.preferences !== undefined && inputs.runBasis !== undefined) {
    throw new PositionRunUsageError(
      "--preferences와 --run-basis는 하나만 지정할 수 있습니다. 이번에 바꾼 조건이 있으면 확정된 선호까지 합친 글을 --run-basis로 넘깁니다.",
    );
  }
  if ((inputs.preferenceFingerprints?.length ?? 0) > 0) {
    if (inputs.preferences === undefined || inputs.runBasis !== undefined) {
      throw new PositionRunUsageError(
        "--preferences-fingerprint는 확정된 선호 파일과 함께 지정할 수 있습니다.",
      );
    }
  }
  return {
    command: command as PositionRunCommand,
    runDirectory,
    inputs,
    runModelArgument,
    preferencesMissing,
  };
}

function resolveCommandRunModel(
  command: string,
  runModelArgument: string | undefined,
): StoredRunModel | undefined {
  if (
    command !== "prepare" &&
    command !== "commit-company-tiers" &&
    command !== "commit-analyses"
  ) {
    return undefined;
  }
  return parseRunModel(resolveRunModel(runModelArgument));
}

export async function collectPositionCandidates(
  paths: RunDirectoryPaths,
  collect = collectLivePostings,
  recheck = recheckStoredWanted,
): Promise<number> {
  const code = await collect({
    jsonOut: paths.postingCandidates,
    source: "all",
    wantedLimit: 120,
    includeTossArticles: false,
    maxFailedSources: DEFAULT_MAX_FAILED_SOURCES,
  });
  if (code === 0) await recheck({ poolPath: paths.postingCandidates });
  return code;
}

/** 실제 수집과 작업 폴더 저장소를 쓰는 기본 동작이다. 테스트는 수집만 대역으로 바꿔 쓴다. */
export const defaultOperations: PositionRunOperations = {
  async prepareCandidateContext(paths, inputs) {
    return prepareCandidateContext(paths, resolveCareerStoreRoot(), inputs);
  },
  collect: collectPositionCandidates,
  listAnalyzable(postings, candidateContextVersion) {
    return createPositionStore().listAnalyzableCandidateIds(
      postings,
      candidateContextVersion,
    );
  },
  async prepare(paths, candidateContextVersion, runModel) {
    return preparePositionAnalysis(
      paths.postingCandidates,
      paths.companyTierQueue,
      paths.analysisQueue,
      candidateContextVersion,
      readPostingOrder(paths).candidateIds,
      runModel,
    );
  },
  collectEvidence: collectEvidenceForRun,
  async commitCompanyTiers(paths, runModel) {
    return completeCompanyTierAssessment(
      paths.companyTierQueue,
      paths.companyTierUpdates,
      paths.analysisQueue,
      readPostingOrder(paths).candidateIds,
      runModel,
    );
  },
  async commitAnalyses(paths, runModel) {
    return commitAnalysesForRun(paths, createPositionStore(), runModel);
  },
  async finalize(paths, analysisRunId, preferencesMissing) {
    return finalizeRecommendation(
      createPositionStore(),
      analysisRunId,
      paths.recommendation,
      paths.report,
      preferencesMissing,
    );
  },
  saveReport(paths) {
    return saveReportCopy(paths.report);
  },
};

/** 실행 폴더는 작업 폴더 `runs/` 아래에 만든다. 실행 공간의 임시 폴더는 작아 큰 수집에서 넘친다. */
function createRunDirectory(): string {
  const runs = join(resolveCareerStoreRoot(), "runs");
  mkdirSync(runs, { recursive: true });
  return mkdtempSync(join(runs, "position-recommendation-"));
}

/** 같은 날 다시 만들면 같은 이름을 덮어쓴다. 「내 파일」 에는 에이전트가 실행마다 따로 넣는다. */
export function saveReportCopy(
  reportPath: string,
  workspaceRoot: string = resolveCareerStoreRoot(),
  now: Date = new Date(),
): string {
  const reports = join(workspaceRoot, "reports");
  mkdirSync(reports, { recursive: true });
  const target = join(
    reports,
    `${formatSeoulIsoDate(now.toISOString())}-position.html`,
  );
  copyFileSync(reportPath, target);
  return target;
}

function requireInput(path: string, description: string): void {
  if (existsSync(path)) return;
  throw new Error(
    `${path} 파일이 없습니다. ${description}을 이 경로에 작성한 뒤 다시 실행하세요.`,
  );
}

/**
 * 앞 단계 명령이 만드는 큐가 없으면 그 명령이 끝나지 않은 것이다.
 * 모델이 큐를 직접 써서 이어 가지 않게, 만들라고 하지 않고 다시 실행할 명령을 알린다.
 */
function requireQueue(
  path: string,
  description: string,
  resumeCommand = "collect 부터",
): void {
  if (existsSync(path)) return;
  throw new Error(
    `${path} 파일이 없습니다. ${description}를 만드는 앞 단계 명령이 끝나지 않았습니다. 이 파일을 직접 만들지 말고 ${resumeCommand} 다시 실행하세요.`,
  );
}

/**
 * 공고 분석 큐가 없을 때 이어 갈 명령이다. 회사 판정 큐나 볼 순서 파일이 남아 있으면 수집은 끝난 것이라
 * 회사 판정 반영이나 `prepare` 부터 하면 된다. 수집을 다시 하면 메모리와 시간이 가장 많이 드는 구간을 또 지난다.
 */
function requireAnalysisQueue(paths: RunDirectoryPaths): void {
  requireQueue(
    paths.analysisQueue,
    "공고 분석 큐",
    existsSync(paths.companyTierQueue)
      ? "commit-company-tiers 를"
      : existsSync(paths.postingOrder)
        ? "prepare 를"
        : "collect 부터",
  );
}

function queueAnalysisRunId(path: string): string {
  const queue = analysisQueueResponseSchema.parse(
    JSON.parse(readFileSync(path, "utf8")) as unknown,
  );
  return queue.analysisRunId;
}

export async function commitAnalysesForRun(
  paths: RunDirectoryPaths,
  client: AnalysisCommitClient = createPositionStore(),
  runModel?: StoredRunModel,
): Promise<AnalysisResult> {
  const result = await commitPositionAnalysis(
    paths.analysisQueue,
    paths.analysisUpdates,
    () => client,
    runModel,
  );
  if (result.modelChanged || result.status !== "partial") return result;

  const latestQueue = analysisQueueResponseSchema.parse(
    await client.getRun(result.analysisRunId),
  );
  writeFileSync(
    paths.analysisQueue,
    `${JSON.stringify(latestQueue, null, 2)}\n`,
    "utf8",
  );
  return result;
}

/** 기준을 넘기는 것을 잊은 실행이 드러나게, 무엇을 받았는지 알린다. 글 내용은 내지 않는다. */
function candidateContextLines(context: CandidateContextSummary): string[] {
  const received = context.basisEmpty
    ? "받지 않음. 빈 기준으로 이어 간다"
    : context.basisKey === "position-preferences"
      ? "확정된 선호"
      : "이번에 따를 기준";
  const source = context.reused ? "(이 실행 폴더에 남은 글을 다시 쓴다)" : "";
  return [
    `후보자 기준: ${received}${source}`,
    `지원 이력: ${context.applicationStateReceived ? "받음" : "받지 않음"}`,
  ];
}

/** 수집한 공고를 저장하고 다음에 채울 회사 판정 큐나 공고 분석 큐를 만든다. */
async function prepareQueues(
  paths: RunDirectoryPaths,
  candidateContextVersion: string,
  operations: PositionRunOperations,
  writeLine: (line: string) => void,
  runModel?: StoredRunModel,
): Promise<void> {
  const result = await operations.prepare(
    paths,
    candidateContextVersion,
    runModel,
  );
  if (result.defaultPolicy)
    writeLine(
      `분석 정책: 정한 적이 없어 기본값을 썼다. 공고 분석 ${result.defaultPolicy.dailyAnalysisLimit}건, 회사 판정 ${result.defaultPolicy.dailyCompanyTierLimit}곳`,
    );
  if (result.companyTierQueuedCount > 0) {
    if (operations.collectEvidence) {
      const collectEvidence = operations.collectEvidence;
      const evidence = await withPeriodicGc(() => collectEvidence(paths));
      writeLine(
        `회사 근거 수집: 회사 ${evidence.companyCount}곳, 근거 ${evidence.evidenceCount}건, 실패 수집기 ${evidence.failedCollectorCount}건`,
      );
      for (const failed of evidence.failedCollectors ?? [])
        writeLine(
          `실패한 수집기: ${failed.diagnostic} (회사 ${failed.companyCount}곳)`,
        );
      if (evidence.failedCollectorCount > 0)
        writeLine(
          "수집기 실패는 그 출처의 근거만 빠진 것이다. 멈추지 않고 저장된 근거로 회사 판정을 이어 간다.",
        );
    }
    writeLine(
      `수집 완료: 후보 ${result.candidateCount}건, ${basename(paths.companyTierQueue)} 준비`,
    );
    const companyCount = writeCompanyTierUpdatesTemplate(paths);
    writeLine(`회사 판정 결과 작성: ${paths.companyTierUpdates}`);
    writeLine(
      `채울 항목: 회사 ${companyCount}곳. results 나 failures에 한 번씩 넣는다.`,
    );
    writeLine("다음 명령: commit-company-tiers");
  } else {
    writeLine(
      `수집 완료: 후보 ${result.candidateCount}건, ${basename(paths.analysisQueue)} 준비`,
    );
    const postingCount = writeAnalysisUpdatesTemplate(paths);
    writeLine(`공고 분석 결과 작성: ${paths.analysisUpdates}`);
    writeLine(
      `채울 항목: 공고 ${postingCount}건. results 나 failures에 한 번씩 넣는다.`,
    );
    writeLine("다음 명령: commit-analyses");
  }
}

export async function runPositionCommand(
  argv: string[],
  options: PositionRunOptions = {},
): Promise<number> {
  const writeLine = options.writeLine ?? console.log;
  if (isPositionSettingsCommand(argv[0]) && !argv.includes("--help")) {
    try {
      return await runPositionSettingsCommand(argv, writeLine);
    } catch (error) {
      if (error instanceof PositionSettingsUsageError)
        throw new PositionRunUsageError(error.message);
      throw error;
    }
  }
  if (argv[0] === "check-exclusions" && !argv.includes("--help")) {
    if (argv.length !== 3 || argv[1] !== "--input" || !argv[2]?.trim())
      throw new PositionRunUsageError(
        "check-exclusions에는 --input <JSON 파일>이 필요합니다.",
      );
    let input: unknown;
    try {
      input = JSON.parse(readFileSync(resolve(argv[2]), "utf8")) as unknown;
    } catch (error) {
      throw new PositionRunUsageError(
        `--input 파일을 JSON 으로 읽지 못했습니다: ${error instanceof Error ? error.message : String(error)}`,
      );
    }
    writeLine(
      JSON.stringify(
        await checkExclusions(createPositionStore(), input, new Date()),
        null,
        2,
      ),
    );
    return 0;
  }
  const parsed = parsePositionRunArgs(argv);
  const runModel = resolveCommandRunModel(
    parsed.command,
    parsed.runModelArgument,
  );
  if (parsed.command === "help") {
    writeLine(positionRunHelp());
    return 0;
  }
  if (parsed.command === "schema") {
    writeLine(
      JSON.stringify(resultFileJsonSchema(parsed.schemaName!), null, 2),
    );
    return 0;
  }

  const operations = options.operations ?? defaultOperations;
  const directory =
    parsed.runDirectory ?? (options.createRunDirectory ?? createRunDirectory)();
  if (parsed.command === "cleanup") {
    let cleanupDirectory: string;
    try {
      cleanupDirectory = validatePositionCleanupDirectory(
        directory,
        resolveCareerStoreRoot(),
      );
    } catch (error) {
      throw new PositionRunUsageError((error as Error).message);
    }
    rmSync(cleanupDirectory, { recursive: true });
    writeLine(`정리 완료: ${basename(cleanupDirectory)}`);
    return 0;
  }
  const paths = runDirectoryPaths(directory);

  if (parsed.command === "collect") {
    mkdirSync(paths.directory, { recursive: true });
    rmSync(paths.companyTierQueue, { force: true });
    rmSync(paths.companyEvidence, { force: true });
    rmSync(paths.analysisQueue, { force: true });
    removePostingOrder(paths);
    writeLine(paths.directory);
    // 준 기준 파일을 읽지 못하면 수집하지 않는다. 기준을 주지 않은 것은 빈 기준으로 이어 간다.
    let context: CandidateContextSummary;
    try {
      context = await operations.prepareCandidateContext(
        paths,
        parsed.inputs ?? {},
      );
      for (const line of candidateContextLines(context)) writeLine(line);
      writeLine(`후보자 맥락 기준 버전: ${context.candidateContextVersion}`);
    } catch (error) {
      (options.writeError ?? console.error)(
        `수집 전 확인 실패: ${error instanceof Error ? error.message : String(error)}`,
      );
      return 1;
    }
    const exitCode = await withPeriodicGc(() => operations.collect(paths));
    if (exitCode !== 0) return exitCode;
    const { listAnalyzable } = operations;
    const { totalCount, listedCount, listPaths } =
      await writePostingOrderTemplate(
        paths,
        listAnalyzable &&
          ((postings) =>
            listAnalyzable(postings, context.candidateContextVersion)),
      );
    writeLine(`수집 완료: 후보 ${totalCount}건`);
    if (listedCount < totalCount)
      writeLine(
        `목록에서 뺀 공고: ${totalCount - listedCount}건. 이미 분석했거나 본문이 부족하거나 제외한 회사의 공고다`,
      );
    for (const path of listPaths) writeLine(`공고 목록: ${path}`);
    writeLine(`볼 순서 작성: ${paths.postingOrder}`);
    writeLine(
      "채울 항목: order 에 이번 기준에 맞을 만한 공고의 번호를 볼 순서대로 넣는다. 맞는 공고가 없으면 빈 배열로 둔다.",
    );
    writeLine("다음 명령: prepare");
    return 0;
  }

  if (parsed.command === "prepare") {
    requireInput(paths.postingOrder, "볼 공고의 순서");
    const chosen = readPostingOrder(paths);
    writeLine(
      `고른 공고: 수집한 ${chosen.totalCount}건 가운데 ${chosen.candidateIds.length}건`,
    );
    // 파일을 주지 않으면 `collect` 가 이 실행 폴더에 옮긴 기준을 다시 읽는다.
    const context = await operations.prepareCandidateContext(paths, {});
    await prepareQueues(
      paths,
      context.candidateContextVersion,
      operations,
      writeLine,
      runModel,
    );
    return 0;
  }

  if (parsed.command === "commit-company-tiers") {
    requireInput(paths.companyTierUpdates, "회사 판정 결과");
    requireQueue(paths.companyTierQueue, "회사 판정 큐");
    const result = await operations.commitCompanyTiers(paths, runModel);
    writeLine(
      `회사 판정 반영: 생성 ${result.createdCount}건, 재사용 ${result.reusedCount}건, 실패 ${result.failedCount}건, 남음 ${result.remainingCount}건`,
    );
    if (result.analysisQueueOutput) {
      const postingCount = writeAnalysisUpdatesTemplate(paths);
      writeLine(`공고 분석 결과 작성: ${paths.analysisUpdates}`);
      writeLine(
        `채울 항목: 공고 ${postingCount}건. results 나 failures에 한 번씩 넣는다.`,
      );
      writeLine("다음 명령: commit-analyses");
    } else {
      writeLine("다음 명령: commit-company-tiers");
    }
    return 0;
  }

  if (parsed.command === "commit-analyses") {
    requireInput(paths.analysisUpdates, "공고 분석 결과");
    requireAnalysisQueue(paths);
    const result = await operations.commitAnalyses(paths, runModel);
    if (result.modelChanged) {
      const postingCount = writeAnalysisUpdatesTemplate(paths);
      writeLine("실행 모델이 바뀌어 남은 공고를 다시 판단해야 합니다.");
      writeLine(`공고 분석 결과 작성: ${paths.analysisUpdates}`);
      writeLine(
        `채울 항목: 공고 ${postingCount}건. results 나 failures에 한 번씩 넣는다.`,
      );
      writeLine("다음 명령: commit-analyses");
      return 0;
    }
    writeLine(
      `공고 분석 반영: 생성 ${result.createdCount}건, 재사용 ${result.reusedCount}건, 실패 ${result.failedCount}건, 남음 ${result.remainingCount}건`,
    );
    if (result.status === "partial") {
      const postingCount = writeAnalysisUpdatesTemplate(paths);
      writeLine(`공고 분석 결과 작성: ${paths.analysisUpdates}`);
      writeLine(
        `채울 항목: 공고 ${postingCount}건. results 나 failures에 한 번씩 넣는다.`,
      );
      writeLine(
        `남은 ${result.remainingCount}건의 분석 결과를 ${paths.analysisUpdates}에 작성하고 같은 명령을 다시 실행하세요.`,
      );
    } else {
      writeLine("다음 명령: finalize");
    }
    return 0;
  }

  requireAnalysisQueue(paths);
  const result = await operations.finalize(
    paths,
    queueAnalysisRunId(paths.analysisQueue),
    parsed.preferencesMissing,
  );
  writeLine(
    `최종화 완료: 순위 ${result.rankingCount}건, 이번 실행 분석 ${result.analyzedNowCount}건, 재사용 ${result.reusedCount}건, 이전 기준 ${result.previousBasisCount}건, 대기 ${result.pendingSummary}`,
  );
  if (result.saveNudge) writeLine("저장하면 다음 날부터 이어 쓴다");
  for (const warning of result.collectionWarnings) writeLine(warning);
  writeLine(
    `산출물: ${basename(paths.recommendation)}, ${basename(paths.report)}`,
  );
  if (operations.saveReport) {
    const reportCopy = operations.saveReport(paths);
    writeLine(`리포트 사본: ${reportCopy}`);
    writeLine(
      `다음 단계: file_space_put 으로 ${reportCopy} 를 「내 파일」 에 넣는다. 넣은 이름이나 넣지 못한 이유를 최종 답변의 「내 파일」 줄에 적는다`,
    );
  }
  return 0;
}

if (import.meta.main) {
  runPositionCommand(process.argv.slice(2))
    .then(process.exit)
    .catch((error) => {
      if (error instanceof PositionRunUsageError) {
        console.error(positionRunHelp());
        console.error(error.message);
        process.exit(2);
      }
      console.error(
        careerStoreFailureLine(error) ??
          (error instanceof Error ? error.message : String(error)),
      );
      process.exit(1);
    });
}
