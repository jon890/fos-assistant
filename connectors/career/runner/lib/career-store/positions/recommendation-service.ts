import type { CareerDatabase } from "../database.ts";
import { CareerStoreError as ApiError } from "../errors.ts";
import { companyKey, stableUuid } from "./hash.ts";
import { inWriteTransaction, type DbClient } from "./client.ts";
import { PolicyRepository } from "./policy-repository.ts";
import { PreferenceRepository } from "./preference-repository.ts";
import {
  CollectionRepository,
  type RecommendationPositionRow,
} from "./collection-repository.ts";
import { CompanyTierRepository } from "./company-tier-repository.ts";
import {
  AnalysisRepository,
  type PositionAnalysisRow,
  type AnalysisRunRow,
  type RecommendationAnalysisRow,
} from "./analysis-repository.ts";
import {
  RecommendationRepository,
  type RecommendationItemRow,
  type StoredRecommendation,
} from "./recommendation-repository.ts";
import {
  type AnalysisPolicy,
  type AnalysisQueueResponse,
  type CompanyPreference,
  type PendingReason,
  type PublicCompanyAssessment,
  type RecommendationResponse,
  companyTierEvidenceSchema,
  companyTierSignalSchema,
  recommendationResponseSchema,
} from "./schema.ts";
import type {
  CompanyTierSource,
  StoredCompanyTierAssessment,
} from "./stored.ts";
import { companyTierProvenanceFields } from "./tier-provenance.ts";
import { groupAnalyses, pendingAnalysisStatusOf } from "./analysis-status.ts";
import { AnalysisQueueView, publicDiagnostics } from "./analysis-queue-view.ts";
import { UNKNOWN_RUN_MODEL_LABEL } from "./run-model.ts";

/** 리포트에 보이는 모델 이름과 분석 날짜다. 모델이 비었으면 "기록 없음" 이고 날짜는 UTC 날짜다. */
function publicAnalysisStamp(
  model: string | null | undefined,
  analyzedAt: string | null | undefined,
): { analyzedModel: string; analyzedAt: string } {
  const date = analyzedAt?.slice(0, 10) ?? "";
  return {
    analyzedModel: model?.trim() ? model.trim() : UNKNOWN_RUN_MODEL_LABEL,
    analyzedAt: /^\d{4}-\d{2}-\d{2}$/.test(date) ? date : "1970-01-01",
  };
}

/** 추천 하나를 조립하는 데 필요한 읽기 전부. 도메인 판단은 담지 않는다. */
type RecommendationInputs = {
  run: AnalysisRunRow;
  positions: RecommendationPositionRow[];
  freshAnalyses: Map<string, RecommendationAnalysisRow>;
  previousAnalyses: Map<
    string,
    {
      decision: "recommend" | "consider" | "hold";
      fitScore: number;
      companyTierAtAnalysis: number;
      analyzedModel: string | null;
      analyzedAt: string;
    }
  >;
  analyses: PositionAnalysisRow[];
  /** 이번 수집이 담은 version 이 본문 부족으로 보류된 공고. */
  bodyMissingPositionIds: Set<string>;
  /** 이번 분석 실행의 큐에 들었지만 분석이 실패한 공고. */
  failedPositionIds: Set<string>;
  preferences: Map<string, CompanyPreference>;
  validAssessments: Map<string, StoredCompanyTierAssessment>;
  diagnostics: Array<{ source: string; status: string; failedCount: number }>;
  personalExcludedCount: number;
  assessmentFailedCount: number;
};

/** 회사 tier 실행이 없는 옛 수집의 회사 tier 계약 버전. 요청 schema 의 기본값과 같다. */
const DEFAULT_COMPANY_TIER_CONTRACT_VERSION = 1;

/** 추천 순위의 1차 기준. 낮을수록 앞이다. */
const DECISION_ORDER = { recommend: 0, consider: 1, hold: 2 } as const;

/** 추천 순위의 4차 기준. 마감이 급한 공고가 앞이다. */
const URGENCY_ORDER = {
  urgent: 0,
  soon: 1,
  normal: 2,
  no_deadline: 3,
  unknown: 4,
} as const;

/** 공고 하나의 회사 tier 와 그 출처. 모델 평가일 때만 평가 본문이 붙는다. */
type ResolvedTier = {
  tier: number;
  source: CompanyTierSource;
  assessment: StoredCompanyTierAssessment | undefined;
};

type RecommendationEntry = {
  position: RecommendationPositionRow;
  analysis: RecommendationAnalysisRow | undefined;
} & ResolvedTier;

function pendingReasonOf(
  inputs: RecommendationInputs,
  positionId: string,
): PendingReason {
  if (inputs.bodyMissingPositionIds.has(positionId)) return "body_missing";
  if (inputs.failedPositionIds.has(positionId)) return "analysis_failed";
  return "not_selected";
}

/** 회사마다 하나씩 고른 tier 출처를 추천 응답의 집계로 바꾼다. */
function tierSourceSummary(
  sources: CompanyTierSource[],
  assessmentFailedCount: number,
) {
  return {
    manualCount: sources.filter((source) => source === "manual").length,
    modelCount: sources.filter((source) => source === "model").length,
    defaultCount: sources.filter((source) => source === "default").length,
    assessmentFailedCount,
  };
}

/** 분석 실행 하나의 추천을 만들고, 지난 실행을 조회한다. */
export class RecommendationService {
  private readonly policies = new PolicyRepository();
  private readonly preferences = new PreferenceRepository();
  private readonly collections = new CollectionRepository();
  private readonly companyTiers = new CompanyTierRepository();
  private readonly analyses = new AnalysisRepository();
  private readonly recommendations = new RecommendationRepository();
  private readonly queueView = new AnalysisQueueView();

  constructor(private readonly db: CareerDatabase) {}

  /** 이 분석 실행의 추천이 저장 권유 문장을 냈는지 본다. */
  isSaveNudgeShown(analysisRunId: string): Promise<boolean> {
    return this.recommendations.isSaveNudgeShown(analysisRunId, this.db);
  }

  /**
   * 분석 실행 하나에 추천을 만든다.
   *
   * 같은 분석 실행에 추천은 하나뿐이다. 이미 만든 것이 있으면 그것을 그대로 돌려준다.
   * `preferencesMissing` 이면 저장 권유를 아직 낸 적이 없을 때만 이번 줄에 표시한다.
   */
  async createRecommendation(
    analysisRunId: string,
    now = new Date().toISOString(),
    preferencesMissing = false,
  ): Promise<RecommendationResponse> {
    return inWriteTransaction(this.db, async (tx) => {
      // 추천 실행 행은 아직 없으므로 그 근거인 분석 실행 행을 잠근다.
      // 이 잠금이 없으면 두 요청이 「추천이 아직 없다」를 함께 읽고 각자 같은 추천을 만들려 한다.
      const run = await this.analyses.lockAnalysisRun(analysisRunId, tx);
      if (!run)
        throw new ApiError(404, "NOT_FOUND", "분석 실행을 찾을 수 없습니다.");
      const stored = await this.recommendations.findStoredRecommendation(
        { analysisRunId },
        tx,
      );
      if (stored) return this.storedRecommendationResponse(stored, tx);
      if (run.status === "pending") {
        throw new ApiError(
          409,
          "VERSION_CONFLICT",
          "분석 실행이 끝나지 않았습니다.",
        );
      }
      const policy = await this.policies.requirePolicy(tx);
      const inputs = await this.recommendationInputs(run, now.slice(0, 10), tx);
      return this.buildRecommendation(
        inputs,
        policy,
        now,
        preferencesMissing,
        tx,
      );
    });
  }

  /**
   * 실행 ID 하나로 수집 실행과 공고 분석 실행과 추천 실행을 조회한다.
   *
   * 셋은 응답 모양이 다르므로 하나로 합치지 않는다.
   * 추천 실행 ID 는 분석 실행 ID 에서 만들어지므로 아직 만들지 않은 추천도 가리킬 수 있다.
   * 그때는 그 자리에서 만든다.
   */
  async getRun(
    id: string,
  ): Promise<AnalysisQueueResponse | RecommendationResponse> {
    const found = await this.recommendations.findRunById(id, this.db);
    if (!found)
      throw new ApiError(404, "NOT_FOUND", "실행을 찾을 수 없습니다.");
    if (found.kind === "recommendation-missing") {
      return this.createRecommendation(found.analysisRunId);
    }
    return inWriteTransaction(this.db, async (tx) => {
      if (found.kind === "recommendation") {
        const stored = await this.recommendations.findStoredRecommendation(
          { recommendationRunId: found.recommendationRunId },
          tx,
        );
        return this.storedRecommendationResponse(stored!, tx);
      }
      // 실행 조회는 정책을 읽지 않는다. 집계에 필요한 두 버전이 실행 행에 있다.
      // 정책이 깨져 있어도 지난 실행은 조회할 수 있어야 한다.
      const stored = await this.analyses.findAnalysisRunWithItems(
        found.analysisRunId,
        tx,
      );
      return this.queueView.response(
        tx,
        stored!.run,
        stored!.items,
        stored!.run.createdAt,
      );
    });
  }

  /**
   * 추천 하나를 조립하는 데 필요한 읽기를 모은다.
   *
   * 회사 tier 실행이 없는 수집은 회사 tier 평가를 도입하기 전에 저장된 것이라 그때의 계약 버전을 쓴다.
   */
  private async recommendationInputs(
    run: AnalysisRunRow,
    today: string,
    tx: DbClient,
  ): Promise<RecommendationInputs> {
    const tierRun = await this.companyTiers.findCompanyTierRunByCollectionRun(
      run.collectionRunId,
      tx,
    );
    const positions = await this.collections.listRecommendationPositions(
      run.collectionRunId,
      tx,
    );
    const companyKeys = [
      ...new Set(positions.map((position) => position.companyKey)),
    ];
    const collection = await this.collections.findCollectionRun(
      run.collectionRunId,
      tx,
    );
    return {
      run,
      positions,
      freshAnalyses: await this.analyses.findFreshAnalyses(
        run.collectionRunId,
        run.candidateContextVersion,
        run.contractVersion,
        today,
        tx,
      ),
      previousAnalyses: await this.analyses.findPreviousBasisAnalyses(
        run.collectionRunId,
        run.candidateContextVersion,
        run.contractVersion,
        tx,
      ),
      analyses: await this.analyses.listAnalysesForCollection(
        run.collectionRunId,
        tx,
      ),
      bodyMissingPositionIds: await this.analyses.listBodyMissingPositionIds(
        run.collectionRunId,
        tx,
      ),
      failedPositionIds: await this.analyses.listFailedPositionIds(
        run.analysisRunId,
        tx,
      ),
      preferences: await this.preferences.findPreferencesFor(companyKeys, tx),
      validAssessments: await this.companyTiers.findValidAssessments(
        companyKeys,
        run.candidateContextVersion,
        tierRun?.contractVersion ?? DEFAULT_COMPANY_TIER_CONTRACT_VERSION,
        today,
        tx,
      ),
      diagnostics: await this.collections.listCollectionDiagnostics(
        run.collectionRunId,
        tx,
      ),
      personalExcludedCount: collection?.personalExcludedCount ?? 0,
      assessmentFailedCount: tierRun
        ? await this.companyTiers.countFailedCompanyTierItems(
            tierRun.companyTierRunId,
            tx,
          )
        : 0,
    };
  }

  /** 사람 override, 유효한 모델 평가, 정책 기본값 순으로 회사 tier 를 정한다. */
  private resolveTier(
    inputs: RecommendationInputs,
    policy: AnalysisPolicy,
    key: string,
  ): ResolvedTier {
    const preference = inputs.preferences.get(key);
    if (preference?.tier != null && preference.disposition !== "benchmark") {
      return { tier: preference.tier, source: "manual", assessment: undefined };
    }
    const assessment = inputs.validAssessments.get(key);
    if (assessment && assessment.recommendedTier !== null) {
      return { tier: assessment.recommendedTier, source: "model", assessment };
    }
    return {
      tier: policy.defaultCompanyTier,
      source: "default",
      assessment: undefined,
    };
  }

  /** 후보 회사와 비교 기준 회사의 공개 가능한 축만 추천 응답에 싣는다. */
  private async companyAssessmentsForRun(
    names: Map<string, string>,
    contextVersion: string,
    contractVersion: number,
    today: string,
    tx: DbClient,
  ): Promise<PublicCompanyAssessment[]> {
    const benchmarks = (await this.preferences.listPreferences(tx)).filter(
      (preference) => preference.disposition === "benchmark",
    );
    for (const benchmark of benchmarks)
      names.set(benchmark.companyKey, benchmark.companyName);
    const assessments = await this.companyTiers.findValidAssessments(
      [...names.keys()],
      contextVersion,
      contractVersion,
      today,
      tx,
    );
    return [...names]
      .sort(([left], [right]) => left.localeCompare(right))
      .map(([key, companyName]) => {
        const assessment = assessments.get(key);
        const evidence = (assessment?.evidence ?? []).flatMap((value) => {
          const parsed = companyTierEvidenceSchema.safeParse(value);
          return parsed.success ? [parsed.data] : [];
        });
        const availableIds = new Set(
          evidence.map((item) => item.id).filter(Boolean),
        );
        const signals = (
          ["growth-scope", "team-growth", "compensation-upside"] as const
        ).map((axis) => {
          const raw = assessment?.signals[axis];
          const parsed = companyTierSignalSchema.safeParse(
            raw && typeof raw === "object" ? { axis, ...raw } : null,
          );
          const signal = parsed.success ? parsed.data : null;
          const evidenceIds =
            signal?.level === "unknown"
              ? []
              : (signal?.evidenceIds.filter((id) => availableIds.has(id)) ??
                []);
          return {
            axis,
            level:
              signal && signal.level !== "unknown" && evidenceIds.length > 0
                ? signal.level
                : ("unknown" as const),
            evidenceIds,
          };
        });
        return {
          companyKey: key,
          companyName,
          disposition: benchmarks.some((item) => item.companyKey === key)
            ? ("benchmark" as const)
            : ("analyze" as const),
          reason: assessment?.reason ?? null,
          signals,
          evidence,
        };
      });
  }

  /**
   * 추천 응답을 조립하고 그 순위를 저장한다.
   *
   * 유효한 분석이 붙은 공고만 순위에 들어가고 나머지는 분석 대기로 남는다.
   */
  private async buildRecommendation(
    inputs: RecommendationInputs,
    policy: AnalysisPolicy,
    now: string,
    preferencesMissing: boolean,
    tx: DbClient,
  ): Promise<RecommendationResponse> {
    const run = inputs.run;
    const entries: RecommendationEntry[] = inputs.positions.map((position) => ({
      position,
      analysis: inputs.freshAnalyses.get(position.positionId),
      ...this.resolveTier(inputs, policy, position.companyKey),
    }));
    const ranked = entries
      .filter(
        (
          entry,
        ): entry is RecommendationEntry & {
          analysis: RecommendationAnalysisRow;
        } => entry.analysis !== undefined,
      )
      .sort(
        (left, right) =>
          DECISION_ORDER[left.analysis.decision] -
            DECISION_ORDER[right.analysis.decision] ||
          right.analysis.fitScore - left.analysis.fitScore ||
          left.tier - right.tier ||
          URGENCY_ORDER[left.position.posting.closeUrgency] -
            URGENCY_ORDER[right.position.posting.closeUrgency] ||
          left.position.positionId.localeCompare(right.position.positionId),
      );
    const analyses = groupAnalyses(inputs.analyses);
    const withoutCurrent = entries.filter((entry) => entry.analysis === undefined);
    const previousBasis = withoutCurrent
      .flatMap((entry) => {
        const previous = inputs.previousAnalyses.get(entry.position.positionId);
        if (!previous) return [];
        return [
          {
            positionId: entry.position.positionId,
            candidateId: entry.position.posting.id,
            company: entry.position.posting.company,
            title: entry.position.posting.title,
            postingUrl: entry.position.posting.url,
            companyTier: previous.companyTierAtAnalysis,
            decision: previous.decision,
            fitScore: previous.fitScore,
            ...publicAnalysisStamp(previous.analyzedModel, previous.analyzedAt),
          },
        ];
      })
      .sort(
        (left, right) =>
          DECISION_ORDER[left.decision] - DECISION_ORDER[right.decision] ||
          right.fitScore - left.fitScore ||
          left.positionId.localeCompare(right.positionId),
      )
      .map(({ positionId: _positionId, fitScore: _fitScore, ...item }) => item);
    const previousIds = new Set(
      previousBasis.map((item) => item.candidateId),
    );
    const pending = withoutCurrent
      .filter((entry) => !previousIds.has(entry.position.posting.id))
      .sort((left, right) =>
        left.position.positionId.localeCompare(right.position.positionId),
      )
      .map((entry) => ({
        candidateId: entry.position.posting.id,
        company: entry.position.posting.company,
        title: entry.position.posting.title,
        postingUrl: entry.position.posting.url,
        companyTier: entry.tier,
        ...companyTierProvenanceFields(entry.source, entry.assessment),
        analysisStatus: pendingAnalysisStatusOf(
          entry.position.contentHash,
          analyses.get(entry.position.positionId) ?? [],
          run.candidateContextVersion,
          run.contractVersion,
        ),
        pendingReason: pendingReasonOf(inputs, entry.position.positionId),
      }));
    const ranking = ranked.map((entry) => ({
      candidateId: entry.position.posting.id,
      company: entry.position.posting.company,
      title: entry.position.posting.title,
      postingUrl: entry.position.posting.url,
      companyTier: entry.tier,
      ...companyTierProvenanceFields(entry.source, entry.assessment),
      decision: entry.analysis.decision,
      fitScore: entry.analysis.fitScore,
      reason: entry.analysis.reason,
      details: entry.analysis.details,
      nextActions: entry.analysis.nextActions,
      ...publicAnalysisStamp(
        entry.analysis.analyzedModel,
        entry.analysis.analyzedAt,
      ),
    }));
    const analyzedNowCount = ranked.filter(
      (entry) => entry.analysis.createdByAnalysisRunId === run.analysisRunId,
    ).length;
    const reusedCount = ranked.length - analyzedNowCount;
    const sourceByCompany = new Map<string, CompanyTierSource>();
    for (const entry of entries)
      sourceByCompany.set(entry.position.companyKey, entry.source);
    const parsed = recommendationResponseSchema.parse({
      schemaVersion: 1,
      recommendationRunId: stableUuid(`recommendation:${run.analysisRunId}`),
      analysisRunId: run.analysisRunId,
      reportDate: now.slice(0, 10),
      generatedAt: now,
      sourceSnapshot: { collectionRunId: run.collectionRunId },
      ranking,
      recommendations: ranking.filter((entry) => entry.decision !== "hold"),
      companyAssessments: await this.companyAssessmentsForRun(
        new Map(
          entries.map((entry) => [
            entry.position.companyKey,
            entry.position.posting.company,
          ]),
        ),
        run.candidateContextVersion,
        (
          await this.companyTiers.findCompanyTierRunByCollectionRun(
            run.collectionRunId,
            tx,
          )
        )?.contractVersion ?? DEFAULT_COMPANY_TIER_CONTRACT_VERSION,
        now.slice(0, 10),
        tx,
      ),
      pendingCandidates: pending,
      previousBasis,
      analysisSummary: {
        activeCount: entries.length,
        analyzedNowCount,
        reusedCount,
        pendingCount: pending.length,
        previousBasisCount: previousBasis.length,
        personalExcludedCount: inputs.personalExcludedCount,
      },
      companyTierSummary: tierSourceSummary(
        [...sourceByCompany.values()],
        inputs.assessmentFailedCount,
      ),
      collectionHealth: {
        candidateCount: entries.length,
        configuredSourceCount: inputs.diagnostics.length,
        warningSources: publicDiagnostics(inputs.diagnostics),
      },
    });
    await this.recommendations.insertRecommendationRun(
      {
        recommendationRunId: parsed.recommendationRunId,
        analysisRunId: run.analysisRunId,
        collectionRunId: run.collectionRunId,
        generatedAt: now,
        analyzedNowCount,
        reusedCount,
        pendingCount: pending.length,
        personalExcludedCount: inputs.personalExcludedCount,
        pendingCandidates: parsed.pendingCandidates,
        previousBasis: parsed.previousBasis,
        saveNudgeShown:
          preferencesMissing &&
          !(await this.recommendations.hasShownSaveNudge(tx))
            ? 1
            : 0,
      },
      ranked.map((entry, index): RecommendationItemRow => ({
        positionId: entry.position.positionId,
        analysisId: entry.analysis.analysisId,
        rankNumber: index + 1,
        decision: entry.analysis.decision,
        companyTier: entry.tier,
        companyTierSource: entry.source,
        companyTierAssessmentId:
          entry.source === "model"
            ? (entry.assessment?.companyTierAssessmentId ?? null)
            : null,
      })),
      tx,
    );
    return parsed;
  }

  /**
   * 저장된 추천을 응답 형태로 다시 만든다.
   *
   * 순위와 집계는 저장한 값을 쓰고, 회사 tier 출처와 수집 진단은 지금 값을 다시 읽는다.
   */
  private async storedRecommendationResponse(
    stored: StoredRecommendation,
    tx: DbClient,
  ): Promise<RecommendationResponse> {
    const assessments = await this.companyTiers.findAssessmentsByIds(
      stored.items.flatMap((item) =>
        item.companyTierAssessmentId ? [item.companyTierAssessmentId] : [],
      ),
      tx,
    );
    const ranking = stored.items.map((item) => ({
      candidateId: item.candidateId,
      company: item.company,
      title: item.title,
      postingUrl: item.postingUrl,
      companyTier: item.companyTier,
      ...companyTierProvenanceFields(
        item.companyTierSource,
        item.companyTierAssessmentId
          ? assessments.get(item.companyTierAssessmentId)
          : undefined,
      ),
      decision: item.decision,
      fitScore: item.fitScore,
      reason: item.reason,
      details: item.details,
      nextActions: item.nextActions,
      ...publicAnalysisStamp(item.analyzedModel, item.analyzedAt),
    }));
    const pendingCandidates = stored.pendingCandidates as Array<{
      company: string;
      companyTierSource?: CompanyTierSource;
    }>;
    // 만드는 경로가 `positions.company_key` 로 모으므로 여기서도 같은 정규화를 쓴다.
    // 표시 이름으로 모으면 대소문자와 공백만 다른 두 표기가 따로 세어져
    // 같은 추천 실행인데 만들 때와 다시 읽을 때의 집계가 달라진다.
    const sourceByCompany = new Map<string, CompanyTierSource>();
    for (const entry of [...ranking, ...pendingCandidates]) {
      sourceByCompany.set(
        companyKey(entry.company),
        entry.companyTierSource ?? "default",
      );
    }
    const diagnostics = await this.collections.listCollectionDiagnostics(
      stored.collectionRunId,
      tx,
    );
    const tierRun = await this.companyTiers.findCompanyTierRunByCollectionRun(
      stored.collectionRunId,
      tx,
    );
    const analysisRun = await this.analyses.findAnalysisRunWithItems(
      stored.analysisRunId,
      tx,
    );
    return recommendationResponseSchema.parse({
      schemaVersion: 1,
      recommendationRunId: stored.recommendationRunId,
      analysisRunId: stored.analysisRunId,
      reportDate: stored.generatedAt.slice(0, 10),
      generatedAt: stored.generatedAt,
      sourceSnapshot: { collectionRunId: stored.collectionRunId },
      ranking,
      recommendations: ranking.filter((entry) => entry.decision !== "hold"),
      companyAssessments: await this.companyAssessmentsForRun(
        new Map(
          [...ranking, ...pendingCandidates].map((entry) => [
            companyKey(entry.company),
            entry.company,
          ]),
        ),
        analysisRun!.run.candidateContextVersion,
        tierRun?.contractVersion ?? DEFAULT_COMPANY_TIER_CONTRACT_VERSION,
        stored.generatedAt.slice(0, 10),
        tx,
      ),
      pendingCandidates,
      previousBasis: stored.previousBasis,
      analysisSummary: {
        activeCount: stored.activeCount,
        analyzedNowCount: stored.analyzedNowCount,
        reusedCount: stored.reusedCount,
        pendingCount: stored.pendingCount,
        previousBasisCount: stored.previousBasis.length,
        personalExcludedCount: stored.personalExcludedCount,
      },
      companyTierSummary: tierSourceSummary(
        [...sourceByCompany.values()],
        tierRun
          ? await this.companyTiers.countFailedCompanyTierItems(
              tierRun.companyTierRunId,
              tx,
            )
          : 0,
      ),
      collectionHealth: {
        candidateCount: stored.activeCount,
        configuredSourceCount: diagnostics.length,
        warningSources: publicDiagnostics(diagnostics),
      },
    });
  }
}
