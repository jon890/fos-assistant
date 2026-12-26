import type { PostingCandidate } from "./posting-candidate.ts";
import type { CareerDatabase } from "../database.ts";
import { CareerStoreError as ApiError } from "../errors.ts";
import {
  companyKey,
  positionContentHash,
  positionIdentity,
  stableUuid,
} from "./hash.ts";
import { todaySeoulIsoDate } from "./seoul-date.ts";
import { inWriteTransaction, type DbClient } from "./client.ts";
import { PolicyRepository } from "./policy-repository.ts";
import { PreferenceRepository } from "./preference-repository.ts";
import { ExclusionRepository } from "./exclusion-repository.ts";
import {
  CompanyEvidenceRepository,
  type CompanyEvidenceRow,
} from "./company-evidence-repository.ts";
import {
  CollectionRepository,
  type CollectionPositionRow,
  type RecommendationPositionRow,
  type UpsertedPosition,
} from "./collection-repository.ts";
import {
  CompanyTierRepository,
  type CompanyTierRunRow,
  type CompanyTierRunItemRow,
  type CompanyTierRunItemUpdate,
} from "./company-tier-repository.ts";
import {
  AnalysisRepository,
  type PositionAnalysisRow,
  type AnalysisRunRow,
  type AnalysisRunItemRow,
  type AnalysisRunItemUpdate,
  type NewAnalysisRow,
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
  type AnalysisResultsRequest,
  type AnalysisResultsResponse,
  type CollectionRequest,
  type CompanyEvidenceRequest,
  type CompanyEvidenceSaveResponse,
  type CompanyPreference,
  type CompanyTierQueueResponse,
  type CompanyTierResultsRequest,
  type CompanyTierResultsResponse,
  type ExclusionsRequest,
  type PendingReason,
  type PositionExclusion,
  type PositionPreparationResponse,
  type PublicCompanyAssessment,
  type RecommendationResponse,
  type StoredCompanyEvidence,
  analysisQueueResponseSchema,
  analysisResultsResponseSchema,
  companyPreferenceSchema,
  companyTierEvidenceSchema,
  companyTierQueueResponseSchema,
  companyTierResultsResponseSchema,
  companyTierSignalSchema,
  positionPreparationResponseSchema,
  recommendationResponseSchema,
} from "./schema.ts";
import type {
  CompanyTierSource,
  StoredCompanyTierAssessment,
} from "./stored.ts";
import { companyTierProvenanceFields } from "./tier-provenance.ts";
import {
  COMPANY_TIER_LEASE_MS,
  DEFAULT_ANALYSIS_CONTRACT_VERSION,
  dateOnlyAfterDays,
} from "./run-rules.ts";
import {
  analysisStatusOf,
  groupAnalyses,
  pendingAnalysisStatusOf,
} from "./analysis-status.ts";

/** 추천 하나를 조립하는 데 필요한 읽기 전부. 도메인 판단은 담지 않는다. */
type RecommendationInputs = {
  run: AnalysisRunRow;
  positions: RecommendationPositionRow[];
  freshAnalyses: Map<string, RecommendationAnalysisRow>;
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

function publicDiagnostics(
  diagnostics: Array<{ source: string; status: string; failedCount: number }>,
) {
  return diagnostics
    .filter(
      (diagnostic) =>
        diagnostic.status === "partial" || diagnostic.status === "failed",
    )
    .sort((left, right) => left.source.localeCompare(right.source))
    .map((diagnostic) => ({
      source: diagnostic.source,
      status: diagnostic.status as "partial" | "failed",
      failedCount: diagnostic.failedCount,
      reason: "일부 공고를 확인하지 못해 후보가 누락됐을 수 있습니다.",
    }));
}

/** 공고를 저장하지 않는 회사인지 본다. 사용자가 제외했거나 비교에만 쓰는 회사다. */
function isSkippedCompany(
  preferences: Map<string, { disposition: string }>,
  posting: PostingCandidate,
): boolean {
  return ["exclude", "benchmark"].includes(
    preferences.get(companyKey(posting.company))?.disposition ?? "",
  );
}

/** 고른 공고의 회사를 처음 나온 순서로 돌려준다. */
function companyOrderOf(request: CollectionRequest): string[] {
  const companies = new Map(
    request.pool.candidates.map((posting) => [
      posting.id,
      companyKey(posting.company),
    ]),
  );
  return [
    ...new Set(request.candidateOrder.flatMap((id) => companies.get(id) ?? [])),
  ];
}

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

/**
 * 포지션 도메인의 정책과 회사 선호와 수집 실행을 다룬다.
 *
 * 상태 전체를 메모리에 올리지 않고 필요한 행만 읽는다.
 * 쓰기는 하나의 transaction 안에서 자기 실행 행을 먼저 잠근 뒤에 진행한다.
 */
export class PositionsService {
  private readonly policies = new PolicyRepository();
  private readonly preferences = new PreferenceRepository();
  private readonly exclusions = new ExclusionRepository();
  private readonly evidence = new CompanyEvidenceRepository();
  private readonly collections = new CollectionRepository();
  private readonly companyTiers = new CompanyTierRepository();
  private readonly analyses = new AnalysisRepository();
  private readonly recommendations = new RecommendationRepository();

  constructor(private readonly db: CareerDatabase) {}

  async configurePolicy(
    policy: AnalysisPolicy,
    now = new Date().toISOString(),
  ): Promise<AnalysisPolicy> {
    await inWriteTransaction(this.db, async (tx) => {
      await this.policies.lockPolicy(tx);
      await this.policies.upsertPolicy(policy, now, tx);
    });
    return policy;
  }

  /** 실행이 쓰는 정책을 돌려준다. 정한 적이 없으면 기본값이고, 저장된 줄이 깨졌으면 409 다. */
  getPolicy(): Promise<AnalysisPolicy> {
    return this.policies.requirePolicy(this.db);
  }

  /** 사용자가 정책을 정한 적이 있는지 알려 준다. 줄이 깨졌어도 정한 것이다. */
  async hasPolicy(): Promise<boolean> {
    return (await this.policies.findPolicy(this.db)) !== undefined;
  }

  async listCompanyPreferences(): Promise<CompanyPreference[]> {
    const preferences = await this.preferences.listPreferences(this.db);
    return preferences.sort((left, right) =>
      left.companyKey.localeCompare(right.companyKey),
    );
  }

  async listActiveCompanyPostings(companyKey: string) {
    return this.collections.listActiveCompanyPostings(companyKey, this.db);
  }

  async updateCompanyPreference(
    companyKeyParam: string,
    value: Omit<CompanyPreference, "updatedAt">,
    now = new Date().toISOString(),
  ): Promise<CompanyPreference> {
    if (value.companyKey !== companyKeyParam) {
      throw new ApiError(
        409,
        "VERSION_CONFLICT",
        "회사 식별자가 요청 경로와 다릅니다.",
      );
    }
    const preference = companyPreferenceSchema.parse({
      ...value,
      updatedAt: now,
    });
    await inWriteTransaction(this.db, (tx) =>
      this.preferences.upsertPreference(preference, tx),
    );
    return preference;
  }

  /**
   * 아직 유효한 개인 공고 제외 규칙을 준다.
   *
   * 판정 기준 날짜는 Seoul 기준이다. `expiresAt` 이 오늘이면 아직 적용하고 다음 날부터 뺀다.
   */
  async listExclusions(now = new Date()): Promise<PositionExclusion[]> {
    return this.exclusions.listExclusions(todaySeoulIsoDate(now), this.db);
  }

  /**
   * 제외 규칙 전체를 받은 배열로 바꾼다.
   *
   * 규칙 하나를 고치는 경로를 두지 않는다. 사람이 한 번에 검토하는 단위가 목록 전체다.
   * 대체와 되읽기를 한 transaction 에서 해, 돌려준 목록이 방금 쓴 것과 어긋나지 않게 한다.
   */
  async replaceExclusions(
    request: ExclusionsRequest,
    now = new Date(),
  ): Promise<PositionExclusion[]> {
    const today = todaySeoulIsoDate(now);
    return inWriteTransaction(this.db, async (tx) => {
      await this.exclusions.lockExclusions(tx);
      await this.exclusions.replaceExclusions(request.exclusions, tx);
      return this.exclusions.listExclusions(today, tx);
    });
  }

  /**
   * 회사 근거를 회사 tier 실행 단위로 저장한다.
   *
   * 실행 행을 먼저 잠근다. ADR-20261202 / career-query-unit-writes 를 따른다.
   * 멱등 키가 다른 두 요청이 같은 실행에 동시에 와도 뒤의 것이 앞의 것을 기다린다.
   *
   * 이미 끝난 실행에는 저장하지 않는다. 그 실행의 판정이 이미 나왔으므로
   * 근거를 더 넣어도 결과에 반영되지 않는다.
   */
  async saveCompanyEvidence(
    companyTierRunId: string,
    request: CompanyEvidenceRequest,
  ): Promise<CompanyEvidenceSaveResponse> {
    return inWriteTransaction(this.db, async (tx) => {
      const run = await this.companyTiers.lockCompanyTierRun(
        companyTierRunId,
        tx,
      );
      if (!run) {
        throw new ApiError(
          404,
          "NOT_FOUND",
          "회사 tier 실행을 찾을 수 없습니다.",
        );
      }
      if (run.status === "completed") {
        throw new ApiError(
          409,
          "VERSION_CONFLICT",
          "이미 끝난 회사 tier 실행에는 근거를 저장할 수 없습니다.",
        );
      }
      const rows: CompanyEvidenceRow[] = request.companies.flatMap((company) =>
        company.evidence.map((evidence) => ({
          ...evidence,
          companyKey: company.companyKey,
        })),
      );
      const saved = await this.evidence.saveCompanyEvidence(rows, tx);
      // 요청 배열 길이가 아니라 이 요청이 다룬 서로 다른 출처 수를 센다.
      // 같은 출처가 한 요청에 두 번 들어오면 하나로 센다.
      // 실제로 바뀐 칸이 있는지는 세지 않는다. 더 오래된 관측을 보내 아무 칸도 바뀌지 않아도
      // 그 키로 행은 남아 있고, 이관 뒤 행 수 대조가 보려는 것이 그 「지금 있는 행」 이다.
      const savedByCompany = new Map<string, number>();
      for (const row of saved) {
        savedByCompany.set(
          row.companyKey,
          (savedByCompany.get(row.companyKey) ?? 0) + 1,
        );
      }
      const companyKeys = [
        ...new Set(request.companies.map((company) => company.companyKey)),
      ];
      return {
        companyTierRunId: run.companyTierRunId,
        companies: companyKeys.map((key) => ({
          companyKey: key,
          savedCount: savedByCompany.get(key) ?? 0,
        })),
      };
    });
  }

  /**
   * 한 회사의 아직 유효한 근거를 준다.
   *
   * 판정 기준 날짜는 Seoul 기준이다. `validUntil` 이 오늘이면 아직 유효하고 다음 날부터 뺀다.
   */
  async listValidCompanyEvidence(
    company: string,
    now = new Date(),
  ): Promise<StoredCompanyEvidence[]> {
    return this.evidence.listValidCompanyEvidence(
      company,
      todaySeoulIsoDate(now),
      this.db,
    );
  }

  /**
   * 이번 기준으로 새로 분석할 수 있는 공고의 후보 id 를 받은 순서대로 돌려준다.
   *
   * 유효한 분석이 있거나 본문 부족으로 보류한 공고, 제외하거나 비교만 하는 회사의 공고는 뺀다.
   * 모델이 이런 공고를 골라도 대기열에 들지 않아, 고를 수 있는 건수만 줄기 때문이다.
   */
  async listAnalyzableCandidateIds(
    postings: PostingCandidate[],
    candidateContextVersion: string,
    now = new Date().toISOString(),
  ): Promise<string[]> {
    return inWriteTransaction(this.db, async (tx) => {
      const settled = await this.analyses.listSettledVersionKeys(
        {
          candidateContextVersion,
          analysisContractVersion: DEFAULT_ANALYSIS_CONTRACT_VERSION,
          today: now.slice(0, 10),
        },
        tx,
      );
      const preferences = await this.preferences.findPreferencesFor(
        [...new Set(postings.map((posting) => companyKey(posting.company)))],
        tx,
      );
      return postings
        .filter(
          (posting) =>
            !isSkippedCompany(preferences, posting) &&
            !settled.has(
              `${positionIdentity(posting)}#${positionContentHash(posting)}`,
            ),
        )
        .map((posting) => posting.id);
    });
  }

  async saveCollection(
    request: CollectionRequest,
    now = new Date().toISOString(),
  ): Promise<PositionPreparationResponse> {
    const collectionRunId = request.pool.collectionRunId;
    const collectedAt = request.pool.collectedAt;
    return inWriteTransaction(this.db, async (tx) => {
      const policy = await this.policies.requirePolicy(tx);
      await this.collections.lockCollectionRun(
        collectionRunId,
        collectedAt,
        tx,
      );
      const existingRun =
        await this.companyTiers.findCompanyTierRunByCollectionRun(
          collectionRunId,
          tx,
        );
      if (existingRun) {
        // 재전송은 처음 저장할 때 tier 실행에 적은 기준 버전으로 응답한다.
        return this.preparationResponse(
          tx,
          existingRun.candidateContextVersion,
          existingRun,
          now,
        );
      }
      const contextVersion = request.candidateContextVersion;

      const upserted = await this.storeCandidates(request, tx);
      await this.collections.upsertDiagnostics(
        collectionRunId,
        request.pool.sourceDiagnostics,
        tx,
      );
      await this.collections.insertCollectionItems(
        collectionRunId,
        upserted,
        tx,
      );
      await this.collections.completeCollectionRun(
        collectionRunId,
        collectedAt,
        upserted.length,
        request.pool.filterSummary.personalExcludedCount,
        tx,
      );

      const run = await this.openCompanyTierRun(
        request,
        policy,
        contextVersion,
        now,
        tx,
      );
      return this.preparationResponse(tx, contextVersion, run, now);
    });
  }

  async saveCompanyTierResults(
    companyTierRunId: string,
    request: CompanyTierResultsRequest,
    now = new Date().toISOString(),
  ): Promise<CompanyTierResultsResponse> {
    return inWriteTransaction(this.db, async (tx) => {
      const policy = await this.policies.requirePolicy(tx);
      const run = await this.companyTiers.lockCompanyTierRun(
        companyTierRunId,
        tx,
      );
      if (!run || run.collectionRunId !== request.collectionRunId) {
        throw new ApiError(
          409,
          "VERSION_CONFLICT",
          "회사 tier 실행과 수집 실행이 일치하지 않습니다.",
        );
      }
      const items = await this.companyTiers.listCompanyTierRunItems(
        companyTierRunId,
        tx,
      );
      const submittedKeys = [
        ...request.results.map((result) => result.companyKey),
        ...request.failures.map((failure) => failure.companyKey),
      ];

      if (run.status === "completed") {
        // 끝난 실행에 같은 본문을 다시 보내면 멱등 응답을 돌려준다.
        // 다만 이 실행이 고르지 않은 회사가 섞여 있으면 받아들이지 않는다.
        // 멱등 키가 다르면 수신 기록을 지나쳐 여기까지 오기 때문이다.
        const known = new Set(items.map((item) => item.companyKey));
        if (submittedKeys.some((key) => !known.has(key))) {
          throw new ApiError(
            409,
            "VERSION_CONFLICT",
            "이 회사 tier 실행이 고르지 않은 회사가 결과에 있습니다.",
          );
        }
        return this.companyTierResultsResponse(
          run.companyTierRunId,
          run.status,
          items,
          false,
        );
      }

      if (
        Date.parse(now) - Date.parse(run.createdAt) >=
        COMPANY_TIER_LEASE_MS
      ) {
        throw new ApiError(
          409,
          "COMPANY_TIER_LEASE_EXPIRED",
          "회사 tier 평가 임차권이 끝나 결과를 반영할 수 없습니다.",
        );
      }

      const openKeys = items
        .filter(
          (item) =>
            item.resultStatus === "pending" || item.resultStatus === "failed",
        )
        .map((item) => item.companyKey);
      if (
        new Set(submittedKeys).size !== submittedKeys.length ||
        submittedKeys.length !== openKeys.length ||
        openKeys.some((key) => !submittedKeys.includes(key))
      ) {
        throw new ApiError(
          409,
          "VERSION_CONFLICT",
          "아직 끝나지 않은 모든 회사의 결과가 한 번씩 필요합니다.",
        );
      }

      const applied = await this.applyCompanyTierResults(
        run,
        policy,
        items,
        request,
        now,
        tx,
      );
      const status = applied.some((item) => item.resultStatus === "failed")
        ? ("partial" as const)
        : ("completed" as const);
      const assessedNowCount = applied.filter(
        (item) => item.resultStatus === "created",
      ).length;
      await this.companyTiers.closeCompanyTierRun(
        run.companyTierRunId,
        status,
        assessedNowCount,
        now,
        tx,
      );
      return this.companyTierResultsResponse(
        run.companyTierRunId,
        status,
        applied,
        true,
      );
    });
  }

  /**
   * 수집 실행 하나에 공고 분석 실행을 연다.
   *
   * 회사 tier 평가가 끝나야 공고의 tier 를 확정할 수 있으므로 그 전에는 만들지 않는다.
   * 이미 만든 실행이 있으면 그 대기열을 그대로 돌려준다.
   * `candidateOrder` 의 공고만 그 순서로 고르고, 정책에서는 상한만 쓴다.
   */
  async createPositionAnalysisRun(
    collectionRunId: string,
    candidateOrder: string[],
    now = new Date().toISOString(),
  ): Promise<AnalysisQueueResponse> {
    return inWriteTransaction(this.db, async (tx) => {
      const policy = await this.policies.requirePolicy(tx);
      const collection = await this.collections.findCollectionRun(
        collectionRunId,
        tx,
      );
      if (!collection)
        throw new ApiError(404, "NOT_FOUND", "수집 실행을 찾을 수 없습니다.");
      await this.collections.lockCollectionRun(
        collectionRunId,
        collection.collectedAt,
        tx,
      );

      const existing = await this.analyses.findAnalysisRunByCollection(
        collectionRunId,
        tx,
      );
      if (existing) {
        const stored = await this.analyses.findAnalysisRunWithItems(
          existing.analysisRunId,
          tx,
        );
        return this.queueResponse(tx, stored!.run, stored!.items, now);
      }

      await this.companyTiers.reclaimExpiredCompanyTierLeases(
        new Date(Date.parse(now) - COMPANY_TIER_LEASE_MS).toISOString(),
        now,
        tx,
      );
      const tierRun = await this.companyTiers.findCompanyTierRunByCollectionRun(
        collectionRunId,
        tx,
      );
      if (!tierRun) {
        throw new ApiError(
          409,
          "COMPANY_TIER_RUN_MISSING",
          "회사 tier 실행이 아직 없습니다.",
        );
      }
      if (tierRun.status === "pending") {
        throw new ApiError(
          409,
          "COMPANY_TIER_RUN_PENDING",
          "회사 tier 평가가 끝나지 않아 공고 분석 실행을 만들 수 없습니다.",
        );
      }

      // 문서를 다시 읽지 않고 같은 수집의 tier 실행 기준 버전을 이어 쓴다.
      // 사이에 다른 기준으로 수집해도 회사 평가를 같은 버전으로 찾는다.
      const contextVersion = tierRun.candidateContextVersion;
      const selected = await this.analyses.selectAnalysisQueue(
        {
          collectionRunId,
          candidateContextVersion: contextVersion,
          analysisContractVersion: DEFAULT_ANALYSIS_CONTRACT_VERSION,
          companyTierContractVersion: tierRun.contractVersion,
          defaultCompanyTier: policy.defaultCompanyTier,
          today: now.slice(0, 10),
          dailyAnalysisLimit: policy.dailyAnalysisLimit,
          candidateOrder,
        },
        tx,
      );
      const run: AnalysisRunRow = {
        analysisRunId: stableUuid(`analysis:${collectionRunId}`),
        collectionRunId,
        candidateContextVersion: contextVersion,
        contractVersion: DEFAULT_ANALYSIS_CONTRACT_VERSION,
        status: selected.length === 0 ? "completed" : "pending",
        analyzedNowCount: 0,
        createdAt: now,
      };
      await this.analyses.insertAnalysisRun(
        run,
        selected.length === 0 ? now : null,
        selected,
        tx,
      );
      const stored = await this.analyses.findAnalysisRunWithItems(
        run.analysisRunId,
        tx,
      );
      return this.queueResponse(tx, run, stored!.items, now);
    });
  }

  /**
   * 분석 결과와 실패를 실행에 반영한다.
   *
   * 아직 끝나지 않은 항목 전체가 한 번씩 와야 반영한다.
   * 실패가 남으면 실행은 `partial` 로 두고 client 가 남은 항목만 다시 보낸다.
   */
  async saveAnalysisResults(
    analysisRunId: string,
    request: AnalysisResultsRequest,
    now = new Date().toISOString(),
  ): Promise<AnalysisResultsResponse> {
    return inWriteTransaction(this.db, async (tx) => {
      const run = await this.analyses.lockAnalysisRun(analysisRunId, tx);
      if (!run || run.collectionRunId !== request.collectionRunId) {
        throw new ApiError(
          409,
          "VERSION_CONFLICT",
          "분석 실행과 수집 실행이 일치하지 않습니다.",
        );
      }
      const items = (await this.analyses.findAnalysisRunWithItems(
        analysisRunId,
        tx,
      ))!.items;
      if (run.status === "completed") {
        return this.resultsResponse(
          run.analysisRunId,
          run.status,
          items,
          false,
        );
      }

      const openIds = items
        .filter(
          (item) =>
            item.resultStatus === "pending" || item.resultStatus === "failed",
        )
        .map((item) => item.positionId);
      const submittedIds = [
        ...request.results.map((result) => result.positionId),
        ...request.failures.map((failure) => failure.positionId),
      ];
      if (
        new Set(submittedIds).size !== submittedIds.length ||
        submittedIds.length !== openIds.length ||
        openIds.some((positionId) => !submittedIds.includes(positionId))
      ) {
        throw new ApiError(
          409,
          "VERSION_CONFLICT",
          "아직 끝나지 않은 모든 공고의 결과가 한 번씩 필요합니다.",
        );
      }

      const applied = await this.applyAnalysisResults(
        run,
        items,
        request,
        now,
        tx,
      );
      const status = applied.some((item) => item.resultStatus === "failed")
        ? ("partial" as const)
        : ("completed" as const);
      const analyzedNowCount = applied.filter(
        (item) => item.resultStatus === "created",
      ).length;
      await this.analyses.updateAnalysisRunStatus(
        run.analysisRunId,
        status,
        analyzedNowCount,
        now,
        tx,
      );
      return this.resultsResponse(run.analysisRunId, status, applied, true);
    });
  }

  /**
   * 분석 실행 하나에 추천을 만든다.
   *
   * 같은 분석 실행에 추천은 하나뿐이다. 이미 만든 것이 있으면 그것을 그대로 돌려준다.
   */
  async createRecommendation(
    analysisRunId: string,
    now = new Date().toISOString(),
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
      return this.buildRecommendation(inputs, policy, now, tx);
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
      return this.queueResponse(
        tx,
        stored!.run,
        stored!.items,
        stored!.run.createdAt,
      );
    });
  }

  // ------------------------------------------------------------------ 내부 흐름
  /** 제외 회사를 뺀 공고를 저장하고, 이번 수집에서 보이지 않은 공고를 내린다. */
  private async storeCandidates(
    request: CollectionRequest,
    tx: DbClient,
  ): Promise<UpsertedPosition[]> {
    const candidates = request.pool.candidates;
    const preferences = await this.preferences.findPreferencesFor(
      [...new Set(candidates.map((posting) => companyKey(posting.company)))],
      tx,
    );
    const accepted = new Map<string, (typeof candidates)[number]>();
    for (const posting of candidates) {
      if (isSkippedCompany(preferences, posting)) continue;
      accepted.set(positionIdentity(posting), posting);
    }
    const postings = [...accepted.values()];
    await this.collections.ensureSources(
      [
        ...postings.map((posting) => posting.source),
        ...request.pool.sourceDiagnostics.map(
          (diagnostic) => diagnostic.source,
        ),
      ],
      tx,
    );
    const upserted = await this.collections.upsertPositions(
      postings,
      request.pool.collectedAt,
      tx,
    );
    await this.collections.markMissingPositionsNotSeen(
      request.pool.sourceDiagnostics
        .filter((diagnostic) => diagnostic.status === "ok")
        .map((diagnostic) => diagnostic.source),
      upserted.map((entry) => entry.positionId),
      tx,
    );
    return upserted;
  }

  private async openCompanyTierRun(
    request: CollectionRequest,
    policy: AnalysisPolicy,
    contextVersion: string,
    now: string,
    tx: DbClient,
  ): Promise<CompanyTierRunRow> {
    await this.companyTiers.reclaimExpiredCompanyTierLeases(
      new Date(Date.parse(now) - COMPANY_TIER_LEASE_MS).toISOString(),
      now,
      tx,
    );
    // 분석한 공고는 다시 고를 수 없다. 그 회사를 뒤에 더하지 않으면 상한에 걸려 못 한 판정을 할 기회가 없다.
    const analyzedCompanies = await this.analyses.listAnalyzedCompanyKeys(
      request.pool.collectionRunId,
      {
        candidateContextVersion: contextVersion,
        analysisContractVersion: DEFAULT_ANALYSIS_CONTRACT_VERSION,
        today: now.slice(0, 10),
      },
      tx,
    );
    const selected = await this.companyTiers.selectCompanyTierQueue(
      request.pool.collectionRunId,
      contextVersion,
      request.companyTierContractVersion,
      now.slice(0, 10),
      policy.dailyCompanyTierLimit,
      [...new Set([...companyOrderOf(request), ...analyzedCompanies])],
      tx,
    );
    const run: CompanyTierRunRow = {
      companyTierRunId: stableUuid(
        `company-tier:${request.pool.collectionRunId}`,
      ),
      collectionRunId: request.pool.collectionRunId,
      candidateContextVersion: contextVersion,
      contractVersion: request.companyTierContractVersion,
      status: selected.length === 0 ? "completed" : "pending",
      assessedNowCount: 0,
      createdAt: now,
    };
    await this.companyTiers.insertCompanyTierRun(
      run,
      selected.length === 0 ? now : null,
      selected,
      tx,
    );
    return run;
  }

  /**
   * 결과와 실패를 실행 항목에 반영한다.
   *
   * 이미 유효한 평가가 있으면 새 평가를 만들지 않고 그것을 다시 쓴다.
   * 그래야 같은 회사를 같은 날 두 번 평가해도 모델 호출 결과가 새 행으로 쌓이지 않는다.
   */
  private async applyCompanyTierResults(
    run: CompanyTierRunRow,
    policy: AnalysisPolicy,
    items: CompanyTierRunItemRow[],
    request: CompanyTierResultsRequest,
    now: string,
    tx: DbClient,
  ): Promise<CompanyTierRunItemRow[]> {
    const byKey = new Map(items.map((item) => [item.companyKey, item]));
    const reusable = await this.companyTiers.findValidAssessments(
      request.results.map((result) => result.companyKey),
      run.candidateContextVersion,
      run.contractVersion,
      now.slice(0, 10),
      tx,
    );
    const created: StoredCompanyTierAssessment[] = [];
    const updates: CompanyTierRunItemUpdate[] = [];
    const applied = items.map((item) => ({ ...item }));
    const appliedByKey = new Map(
      applied.map((item) => [item.companyKey, item]),
    );

    for (const result of request.results) {
      const item = byKey.get(result.companyKey)!;
      const existing = reusable.get(result.companyKey);
      const assessment: StoredCompanyTierAssessment = existing ?? {
        companyTierAssessmentId: crypto.randomUUID(),
        companyKey: result.companyKey,
        companyName: item.companyName,
        candidateContextVersion: run.candidateContextVersion,
        contractVersion: run.contractVersion,
        createdByCompanyTierRunId: run.companyTierRunId,
        recommendedTier: result.recommendedTier,
        confidence: result.confidence,
        reason: result.reason,
        assessment: result.assessment ?? null,
        signals: Object.fromEntries(
          result.signals.map((signal) => [
            signal.axis,
            {
              level: signal.level,
              evidenceIds: signal.evidenceIds,
            },
          ]),
        ),
        evidence: structuredClone(result.evidence),
        assumptions: [...result.assumptions],
        assessedAt: now,
        validUntil: [
          dateOnlyAfterDays(now, policy.companyTierStaleAfterDays),
          ...result.evidence
            .map((entry) => entry.validUntil)
            .filter((entry): entry is string => Boolean(entry)),
          ...(result.validUntil ? [result.validUntil] : []),
        ].sort()[0]!,
      };
      if (!existing) created.push(assessment);
      const resultStatus = existing
        ? ("reused" as const)
        : ("created" as const);
      updates.push({
        companyTierRunId: run.companyTierRunId,
        companyKey: result.companyKey,
        resultStatus,
        companyTierAssessmentId: assessment.companyTierAssessmentId,
        failureCode: null,
        completedAt: now,
      });
      const target = appliedByKey.get(result.companyKey)!;
      target.resultStatus = resultStatus;
      target.companyTierAssessmentId = assessment.companyTierAssessmentId;
      target.failureCode = null;
      target.attemptCount += 1;
    }

    for (const failure of request.failures) {
      updates.push({
        companyTierRunId: run.companyTierRunId,
        companyKey: failure.companyKey,
        resultStatus: "failed",
        companyTierAssessmentId: null,
        failureCode: failure.failureCode,
        completedAt: now,
      });
      const target = appliedByKey.get(failure.companyKey)!;
      target.resultStatus = "failed";
      target.companyTierAssessmentId = null;
      target.failureCode = failure.failureCode;
      target.attemptCount += 1;
    }

    await this.companyTiers.insertCompanyTierAssessments(created, tx);
    await this.companyTiers.updateCompanyTierRunItems(updates, tx);
    return applied;
  }

  /**
   * 결과와 실패를 실행 항목에 반영한다.
   *
   * 같은 공고 version 에 같은 두 버전 조합의 분석이 이미 있으면 새로 만들지 않고 그것을 잇는다.
   * 새로 만든 분석에는 이 실행을 생성 출처로 남긴다.
   * 항목의 `result_status` 와 분석의 `created_by_analysis_run_id` 가 같은 사실을 두 자리에 담으므로
   * 둘을 한 transaction 안에서 함께 쓴다.
   */
  private async applyAnalysisResults(
    run: AnalysisRunRow,
    items: AnalysisRunItemRow[],
    request: AnalysisResultsRequest,
    now: string,
    tx: DbClient,
  ): Promise<AnalysisRunItemRow[]> {
    const byId = new Map(items.map((item) => [item.positionId, item]));
    const reusable = await this.analyses.findAnalysesForVersions(
      request.results.map(
        (result) => byId.get(result.positionId)!.positionVersionId,
      ),
      run.candidateContextVersion,
      run.contractVersion,
      tx,
    );
    const created: NewAnalysisRow[] = [];
    const updates: AnalysisRunItemUpdate[] = [];
    const applied = items.map((item) => ({ ...item }));
    const appliedById = new Map(applied.map((item) => [item.positionId, item]));

    // 정책은 새 분석의 보관 기한을 정할 때만 필요하다. 실패만 온 요청은 정책이 깨져 있어도 반영한다.
    const staleAfterDays =
      request.results.length === 0
        ? 0
        : (await this.policies.requirePolicy(tx)).staleAfterDays;
    for (const result of request.results) {
      const item = byId.get(result.positionId)!;
      const existingId = reusable.get(item.positionVersionId);
      const analysisId = existingId ?? crypto.randomUUID();
      if (!existingId) {
        created.push({
          ...result,
          analysisId,
          positionVersionId: item.positionVersionId,
          candidateContextVersion: run.candidateContextVersion,
          contractVersion: run.contractVersion,
          createdByAnalysisRunId: run.analysisRunId,
          analyzedAt: now,
          validUntil: dateOnlyAfterDays(now, staleAfterDays),
          companyTierAtAnalysis: item.companyTier,
        });
      }
      const resultStatus = existingId
        ? ("reused" as const)
        : ("created" as const);
      updates.push({
        analysisRunId: run.analysisRunId,
        positionId: result.positionId,
        resultStatus,
        analysisId,
        failureCode: null,
        completedAt: now,
      });
      const target = appliedById.get(result.positionId)!;
      target.resultStatus = resultStatus;
      target.analysisId = analysisId;
      target.failureCode = null;
      target.attemptCount += 1;
    }

    for (const failure of request.failures) {
      updates.push({
        analysisRunId: run.analysisRunId,
        positionId: failure.positionId,
        resultStatus: "failed",
        analysisId: null,
        failureCode: failure.failureCode,
        completedAt: now,
      });
      const target = appliedById.get(failure.positionId)!;
      target.resultStatus = "failed";
      target.analysisId = null;
      target.failureCode = failure.failureCode;
      target.attemptCount += 1;
    }

    await this.analyses.insertAnalyses(created, tx);
    await this.analyses.updateAnalysisRunItems(updates, tx);
    return applied;
  }

  private async queueResponse(
    tx: DbClient,
    run: AnalysisRunRow,
    items: AnalysisRunItemRow[],
    generatedAt: string,
  ): Promise<AnalysisQueueResponse> {
    const positions = await this.collections.listCollectionPositions(
      run.collectionRunId,
      tx,
    );
    return analysisQueueResponseSchema.parse({
      schemaVersion: 2,
      collectionRunId: run.collectionRunId,
      analysisRunId: run.analysisRunId,
      generatedAt,
      candidates: items.map((item) => ({
        positionId: item.positionId,
        candidateId: item.candidateId,
        contentHash: item.contentHash,
        analysisStatus: item.analysisStatus,
        companyTier: item.companyTier,
        resultStatus: item.resultStatus,
        posting: item.posting,
      })),
      summary: await this.analysisSummary(
        tx,
        run.collectionRunId,
        positions,
        run.candidateContextVersion,
        run.contractVersion,
        generatedAt,
      ),
    });
  }

  private resultsResponse(
    analysisRunId: string,
    status: "pending" | "partial" | "completed",
    items: AnalysisRunItemRow[],
    applied: boolean,
  ): AnalysisResultsResponse {
    const count = (value: AnalysisRunItemRow["resultStatus"]) =>
      items.filter((item) => item.resultStatus === value).length;
    return analysisResultsResponseSchema.parse({
      analysisRunId,
      status,
      createdCount: count("created"),
      reusedCount: count("reused"),
      failedCount: count("failed"),
      remainingCount: count("pending") + count("failed"),
      applied,
    });
  }

  // ------------------------------------------------------------------ 추천 조립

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
    const pending = entries
      .filter((entry) => entry.analysis === undefined)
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
      analysisSummary: {
        activeCount: entries.length,
        analyzedNowCount,
        reusedCount,
        pendingCount: pending.length,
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
      analysisSummary: {
        activeCount: stored.activeCount,
        analyzedNowCount: stored.analyzedNowCount,
        reusedCount: stored.reusedCount,
        pendingCount: stored.pendingCount,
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

  // ------------------------------------------------------------------ 응답 조립

  /**
   * 수집 응답을 조립한다.
   *
   * 분석 계약 버전은 언제나 `DEFAULT_ANALYSIS_CONTRACT_VERSION` 이다.
   * `position_collection_runs` 에 요청이 보낸 값을 담는 열이 없어 되읽을 수 없고,
   * 첫 호출과 재호출이 다른 값을 쓰면 같은 본문이 다른 응답을 낸다. ADR-20261202 / career-query-unit-writes 가 그렇게 정했다.
   */
  private async preparationResponse(
    tx: DbClient,
    contextVersion: string,
    run: CompanyTierRunRow,
    generatedAt: string,
  ): Promise<PositionPreparationResponse> {
    const positions = await this.collections.listCollectionPositions(
      run.collectionRunId,
      tx,
    );
    return positionPreparationResponseSchema.parse({
      schemaVersion: 2,
      collectionRunId: run.collectionRunId,
      generatedAt,
      companyTierQueue: await this.companyTierQueueResponse(
        tx,
        run,
        positions,
        generatedAt,
      ),
      summary: await this.analysisSummary(
        tx,
        run.collectionRunId,
        positions,
        contextVersion,
        DEFAULT_ANALYSIS_CONTRACT_VERSION,
        generatedAt,
      ),
    });
  }

  /**
   * 대기열 집계를 만든다.
   *
   * 후보 문맥 버전을 인자로 받는다. 실행이 이미 있으면 그 실행 행의 값을 써야 한다.
   * 지금 정책의 값을 쓰면 정책을 바꾼 뒤 같은 실행을 조회할 때 모든 후보가
   * 유효하지 않은 것으로 집계된다.
   */
  private async analysisSummary(
    tx: DbClient,
    collectionRunId: string,
    positions: CollectionPositionRow[],
    candidateContextVersion: string,
    analysisContractVersion: number,
    generatedAt: string,
  ) {
    const collection = await this.collections.findCollectionRun(
      collectionRunId,
      tx,
    );
    const diagnostics = await this.collections.listCollectionDiagnostics(
      collectionRunId,
      tx,
    );
    const analyses = groupAnalyses(
      await this.analyses.listAnalysesForCollection(collectionRunId, tx),
    );
    const statuses = positions.map((position) =>
      analysisStatusOf(
        position.contentHash,
        analyses.get(position.positionId) ?? [],
        candidateContextVersion,
        analysisContractVersion,
        generatedAt,
      ),
    );
    const analysisRun = await this.analyses.findAnalysisRunByCollection(
      collectionRunId,
      tx,
    );
    const items = analysisRun?.resultStatuses ?? [];
    return {
      activeCount: positions.length,
      reusedCount: statuses.filter((status) => status === "fresh").length,
      queuedCount: items.length,
      pendingCount: statuses.filter((status) => status !== "fresh").length,
      personalExcludedCount: collection?.personalExcludedCount ?? 0,
      newCount: statuses.filter((status) => status === "new").length,
      changedCount: statuses.filter((status) => status === "changed").length,
      staleCount: statuses.filter((status) => status === "stale").length,
      completedCount: items.filter(
        (status) => status === "created" || status === "reused",
      ).length,
      failedCount: items.filter((status) => status === "failed").length,
      warningSourceCount: publicDiagnostics(diagnostics).length,
    };
  }

  private async companyTierQueueResponse(
    tx: DbClient,
    run: CompanyTierRunRow,
    positions: CollectionPositionRow[],
    generatedAt: string,
  ): Promise<CompanyTierQueueResponse> {
    const items = await this.companyTiers.listCompanyTierRunItems(
      run.companyTierRunId,
      tx,
    );
    const companyKeys = [
      ...new Set(positions.map((position) => position.companyKey)),
    ];
    const preferences = await this.preferences.findPreferencesFor(
      [...new Set([...companyKeys, ...items.map((item) => item.companyKey)])],
      tx,
    );
    const valid = await this.companyTiers.findValidAssessments(
      companyKeys,
      run.candidateContextVersion,
      run.contractVersion,
      generatedAt.slice(0, 10),
      tx,
    );
    const latest = await this.companyTiers.findLatestAssessments(
      items.map((item) => item.companyKey),
      run.candidateContextVersion,
      run.contractVersion,
      tx,
    );
    const urlsByCompany = new Map<string, string[]>();
    for (const position of positions) {
      const urls = urlsByCompany.get(position.companyKey) ?? [];
      if (urls.length < 3) urls.push(position.postingUrl);
      urlsByCompany.set(position.companyKey, urls);
    }
    const manualCount = companyKeys.filter(
      (key) => preferences.get(key)?.tier != null,
    ).length;
    const modelCount = companyKeys.filter(
      (key) =>
        preferences.get(key)?.tier == null &&
        valid.get(key)?.recommendedTier != null,
    ).length;
    return companyTierQueueResponseSchema.parse({
      schemaVersion: 1,
      collectionRunId: run.collectionRunId,
      companyTierRunId: run.companyTierRunId,
      generatedAt,
      status: run.status,
      companies: items.map((item) => ({
        companyKey: item.companyKey,
        companyName: item.companyName,
        assessmentStatus: item.assessmentStatus,
        activePositionCount: item.activePositionCount,
        representativePostingUrls: urlsByCompany.get(item.companyKey) ?? [],
        ...(preferences.get(item.companyKey)?.disposition === "benchmark"
          ? { disposition: "benchmark" }
          : {}),
        priorTier: item.priorTier,
        priorReason:
          item.assessmentStatus === "new"
            ? null
            : (latest.get(item.companyKey)?.reason ?? null),
        priorValidUntil:
          item.assessmentStatus === "new"
            ? null
            : (latest.get(item.companyKey)?.validUntil ?? null),
      })),
      summary: {
        activeCompanyCount: companyKeys.length,
        manualCount,
        modelCount,
        defaultCount: companyKeys.length - manualCount - modelCount,
        queuedCount: items.length,
        newCount: items.filter((item) => item.assessmentStatus === "new")
          .length,
        staleCount: items.filter((item) => item.assessmentStatus === "stale")
          .length,
        completedCount: items.filter(
          (item) =>
            item.resultStatus === "created" || item.resultStatus === "reused",
        ).length,
        failedCount: items.filter((item) => item.resultStatus === "failed")
          .length,
        pendingCount: items.filter((item) => item.resultStatus === "pending")
          .length,
      },
    });
  }

  private companyTierResultsResponse(
    companyTierRunId: string,
    status: "pending" | "partial" | "completed",
    items: CompanyTierRunItemRow[],
    applied: boolean,
  ): CompanyTierResultsResponse {
    const count = (value: CompanyTierRunItemRow["resultStatus"]) =>
      items.filter((item) => item.resultStatus === value).length;
    return companyTierResultsResponseSchema.parse({
      companyTierRunId,
      status,
      createdCount: count("created"),
      reusedCount: count("reused"),
      failedCount: count("failed"),
      remainingCount: count("pending") + count("failed"),
      applied,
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
}
