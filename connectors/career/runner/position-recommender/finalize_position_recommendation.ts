#!/usr/bin/env bun
import {
  existsSync,
  mkdirSync,
  renameSync,
  rmSync,
  writeFileSync,
} from "node:fs";
import { dirname, resolve } from "node:path";
import { runCli, type CliSpec } from "../lib/cli.ts";
import type { RecommendationResponse } from "../lib/career-store/positions/schema.ts";
import { collectionWarningLines } from "./recommendation/final-answer.ts";
import { pendingSummary } from "./recommendation/pending.ts";
import {
  RecommendationRun,
  type RecommendationRunType,
} from "./recommendation/schema.ts";
import { createPositionStore, type PositionStore } from "./position-store.ts";

type FinalizeClient = Pick<PositionStore, "createRecommendation"> &
  Partial<Pick<PositionStore, "saveNudgeShown">>;
import { loadRenderAssets } from "./render/assets.ts";
import { renderRecommendationHtml } from "./render/recommendation-html.ts";
import { validateReportHtml } from "./render/validate-report-html.ts";

function unique(values: string[]): string[] {
  return [...new Set(values)];
}

function removeIfPresent(path: string): void {
  rmSync(path, { force: true });
}

function replaceOutputPair(
  jsonPath: string,
  jsonContent: string,
  htmlPath: string,
  htmlContent: string,
): void {
  const suffix = crypto.randomUUID();
  const temporaryJson = `${jsonPath}.${suffix}.tmp`;
  const temporaryHtml = `${htmlPath}.${suffix}.tmp`;
  const backupJson = `${jsonPath}.${suffix}.bak`;
  const backupHtml = `${htmlPath}.${suffix}.bak`;
  const hadJson = existsSync(jsonPath);
  const hadHtml = existsSync(htmlPath);
  let installedJson = false;
  let installedHtml = false;

  writeFileSync(temporaryJson, jsonContent, "utf8");
  writeFileSync(temporaryHtml, htmlContent, "utf8");
  try {
    if (hadJson) renameSync(jsonPath, backupJson);
    if (hadHtml) renameSync(htmlPath, backupHtml);
    renameSync(temporaryJson, jsonPath);
    installedJson = true;
    renameSync(temporaryHtml, htmlPath);
    installedHtml = true;
  } catch (error) {
    if (installedJson) removeIfPresent(jsonPath);
    if (installedHtml) removeIfPresent(htmlPath);
    if (hadJson && existsSync(backupJson)) renameSync(backupJson, jsonPath);
    if (hadHtml && existsSync(backupHtml)) renameSync(backupHtml, htmlPath);
    removeIfPresent(temporaryJson);
    removeIfPresent(temporaryHtml);
    throw error;
  }
  removeIfPresent(backupJson);
  removeIfPresent(backupHtml);
}

function countUnknownCompanies(
  companies: RecommendationResponse["companyAssessments"],
) {
  return Object.fromEntries(
    ["growth-scope", "team-growth", "compensation-upside"].map((axis) => [
      axis,
      companies.filter(
        (company) =>
          company.disposition === "analyze" &&
          company.signals.find((signal) => signal.axis === axis)?.level ===
            "unknown",
      ).length,
    ]),
  ) as Record<"growth-scope" | "team-growth" | "compensation-upside", number>;
}

export function recommendationRunFromBackend(
  response: RecommendationResponse,
): RecommendationRunType {
  const unknownCompanyCounts = countUnknownCompanies(
    response.companyAssessments,
  );
  return RecommendationRun.parse({
    schemaVersion: 12,
    reportDate: response.reportDate,
    generatedAt: response.generatedAt,
    summary: [
      `활성 공고 ${response.analysisSummary.activeCount}건 중 이번 실행 분석 ${response.analysisSummary.analyzedNowCount}건, 재사용 ${response.analysisSummary.reusedCount}건, 대기 ${pendingSummary(response.pendingCandidates)}입니다.`,
      `개인 제외 ${response.analysisSummary.personalExcludedCount}건을 수집 전에 제거했습니다.`,
      `회사 평가 실패 ${response.companyTierSummary.assessmentFailedCount}건입니다.`,
      `근거 없음 회사는 기술 성장 ${unknownCompanyCounts["growth-scope"]}곳, 팀 성장 ${unknownCompanyCounts["team-growth"]}곳, 보상과 복지 ${unknownCompanyCounts["compensation-upside"]}곳입니다.`,
    ],
    ranking: response.ranking,
    recommendations: response.recommendations.map((item) => ({
      ...item,
      label: item.decision === "recommend" ? "추천" : "검토",
    })),
    companyAssessments: response.companyAssessments,
    pendingCandidates: response.pendingCandidates,
    previousBasis: response.previousBasis,
    analysisSummary: response.analysisSummary,
    companyTierSummary: response.companyTierSummary,
    collectionHealth: response.collectionHealth,
    nextActions: unique(
      response.recommendations.flatMap((item) => item.nextActions),
    ),
    sourceSnapshot: response.sourceSnapshot,
  });
}

export async function finalizeRecommendation(
  client: FinalizeClient,
  analysisRunId: string,
  outputJson: string,
  outputHtml: string,
  preferencesMissing = false,
) {
  const response = await client.createRecommendation(
    analysisRunId,
    `recommendation:${analysisRunId}`,
    preferencesMissing,
  );
  const saveNudge = preferencesMissing
    ? ((await client.saveNudgeShown?.(analysisRunId)) ?? false)
    : false;
  const run = recommendationRunFromBackend(response);
  const html = renderRecommendationHtml(
    run,
    loadRenderAssets(),
    run.generatedAt,
  );
  const errors = validateReportHtml(html, run);
  if (errors.length > 0)
    throw new Error(`추천 HTML 검증 실패: ${errors.join("; ")}`);

  const jsonPath = resolve(outputJson);
  const htmlPath = resolve(outputHtml);
  mkdirSync(dirname(jsonPath), { recursive: true });
  mkdirSync(dirname(htmlPath), { recursive: true });
  replaceOutputPair(
    jsonPath,
    `${JSON.stringify(run, null, 2)}\n`,
    htmlPath,
    html,
  );
  return {
    recommendationRunId: response.recommendationRunId,
    rankingCount: run.ranking.length,
    ...run.analysisSummary,
    pendingSummary: pendingSummary(run.pendingCandidates),
    warningSourceCount: run.collectionHealth.warningSources.length,
    unknownCompanyCounts: countUnknownCompanies(run.companyAssessments),
    collectionWarnings: collectionWarningLines(run),
    outputJson: jsonPath,
    outputHtml: htmlPath,
    saveNudge,
  };
}

const spec: CliSpec = {
  name: "finalize_position_recommendation.ts",
  summary: "Backend 추천 입력을 JSON과 검증된 HTML로 최종화한다.",
  options: {
    "--analysis-run-id": { value: true, description: "분석 실행 ID" },
    "--output-json": { value: true, description: "추천 JSON 출력" },
    "--output-html": { value: true, description: "추천 HTML 출력" },
  },
};

if (import.meta.main) {
  await runCli(spec, async ({ options }) => {
    const analysisRunId = options["--analysis-run-id"];
    const outputJson = options["--output-json"];
    const outputHtml = options["--output-html"];
    if (
      typeof analysisRunId !== "string" ||
      typeof outputJson !== "string" ||
      typeof outputHtml !== "string"
    ) {
      throw new Error(
        "--analysis-run-id, --output-json과 --output-html이 필요합니다.",
      );
    }
    const result = await finalizeRecommendation(
      createPositionStore(),
      analysisRunId,
      outputJson,
      outputHtml,
    );
    return { passed: true, ...result };
  });
}
