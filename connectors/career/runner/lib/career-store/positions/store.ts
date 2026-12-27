import type { PostingCandidate } from "./posting-candidate.ts";
import { z } from "zod";
import type { CareerDatabase } from "../database.ts";
import { CareerStoreError } from "../errors.ts";
import { runWithReceipt } from "../receipts.ts";
import { parseRequest } from "../validate.ts";
import {
  analysisPolicySchema,
  analysisQueueResponseSchema,
  analysisRunRequestSchema,
  analysisResultsRequestSchema,
  analysisResultsResponseSchema,
  collectionRequestSchema,
  companyActivePostingSchema,
  companyEvidenceRequestSchema,
  companyEvidenceSaveResponseSchema,
  companyPreferenceSchema,
  companyPreferenceUpdateSchema,
  companyTierResultsRequestSchema,
  companyTierResultsResponseSchema,
  exclusionsRequestSchema,
  positionExclusionSchema,
  positionPreparationResponseSchema,
  recommendationResponseSchema,
  storedCompanyEvidenceSchema,
  type AnalysisPolicy,
  type AnalysisQueueResponse,
  type AnalysisResultsResponse,
  type CompanyActivePosting,
  type CompanyEvidenceSaveResponse,
  type CompanyPreference,
  type CompanyTierResultsResponse,
  type PositionExclusion,
  type PositionPreparationResponse,
  type RecommendationResponse,
  type StoredCompanyEvidence,
} from "./schema.ts";
import { AnalysisService } from "./analysis-service.ts";
import { CollectionService } from "./collection-service.ts";
import { CompanyTierService } from "./company-tier-service.ts";
import { ExclusionService } from "./exclusion-service.ts";
import { PolicyService } from "./policy-service.ts";
import { PreferenceService } from "./preference-service.ts";
import { RecommendationService } from "./recommendation-service.ts";
import type { RunModelSync, StoredRunModel } from "./run-model.ts";

/**
 * 공고 추천의 저장 모듈이다. 커리어 Backend 의 HTTP 경로 하나가 메서드 하나이고
 * 입력과 출력이 그 요청·응답 본문과 같다(ADR-146).
 *
 * 쓰기 메서드는 본문을 계약 schema 로 검사하고, 같은 멱등 키의 재전송에는 처음 응답을 돌려준다.
 */
export class PositionStore {
  private readonly analyses: AnalysisService;
  private readonly collections: CollectionService;
  private readonly companyTiers: CompanyTierService;
  private readonly exclusions: ExclusionService;
  private readonly policies: PolicyService;
  private readonly preferences: PreferenceService;
  private readonly recommendations: RecommendationService;

  constructor(private readonly db: CareerDatabase) {
    this.analyses = new AnalysisService(db);
    this.collections = new CollectionService(db);
    this.companyTiers = new CompanyTierService(db);
    this.exclusions = new ExclusionService(db);
    this.policies = new PolicyService(db);
    this.preferences = new PreferenceService(db);
    this.recommendations = new RecommendationService(db);
  }

  /** 이번 기준으로 새로 분석할 수 있는 공고의 후보 id 다. 저장하지 않고 읽기만 한다. */
  listAnalyzableCandidateIds(
    postings: PostingCandidate[],
    candidateContextVersion: string,
  ): Promise<string[]> {
    return this.collections.listAnalyzableCandidateIds(
      postings,
      candidateContextVersion,
    );
  }

  /** `POST /collection-runs` */
  saveCollection(
    body: unknown,
    idempotencyKey: string,
    /** 다시 보기에서 모델 단계를 견줄 때 쓴다. 영수증 본문 밖이다. */
    runModel?: StoredRunModel | null,
  ): Promise<PositionPreparationResponse> {
    const currentTier = runModel?.tier ?? null;
    return runWithReceipt(this.db, idempotencyKey, body, 201, async () =>
      positionPreparationResponseSchema.parse(
        await this.collections.saveCollection(
          parseRequest(collectionRequestSchema, body),
          new Date().toISOString(),
          currentTier,
        ),
      ),
    );
  }

  /**
   * `POST /collection-runs/{id}/analysis-runs`
   *
   * 모델은 영수증 본문에 넣지 않는다. 모델만 달라도 같은 요청이다.
   * 이미 있는 실행의 모델은 여기서 고치지 않고 `recordAnalysisRunModel` 이 적는다.
   */
  createPositionAnalysisRun(
    collectionRunId: string,
    idempotencyKey: string,
    candidateOrder: string[],
    runModel?: StoredRunModel | null,
  ): Promise<AnalysisQueueResponse> {
    const body = { schemaVersion: 1, candidateOrder };
    return runWithReceipt(this.db, idempotencyKey, body, 201, async () =>
      analysisQueueResponseSchema.parse(
        await this.analyses.createPositionAnalysisRun(
          collectionRunId,
          parseRequest(analysisRunRequestSchema, body).candidateOrder,
          new Date().toISOString(),
          runModel ?? null,
        ),
      ),
    );
  }

  /** 결과 틀을 쓰는 명령이 실행 줄에 모델을 적는다. 영수증을 만들지 않는다. */
  recordAnalysisRunModel(
    analysisRunId: string,
    model: StoredRunModel,
  ): Promise<void> {
    return this.analyses.recordAnalysisRunModel(analysisRunId, model);
  }

  /** 반영 직전 모델 비교다. 영수증 밖의 트랜잭션에서 실행 줄만 고친다. */
  syncAnalysisRunModel(
    analysisRunId: string,
    model: StoredRunModel,
  ): Promise<RunModelSync> {
    return this.analyses.syncAnalysisRunModel(analysisRunId, model);
  }

  /** `POST /company-tier-runs/{id}/results` */
  saveCompanyTierResults(
    companyTierRunId: string,
    body: unknown,
    idempotencyKey: string,
  ): Promise<CompanyTierResultsResponse> {
    return runWithReceipt(this.db, idempotencyKey, body, 200, async () =>
      companyTierResultsResponseSchema.parse(
        await this.companyTiers.saveCompanyTierResults(
          companyTierRunId,
          parseRequest(companyTierResultsRequestSchema, body),
        ),
      ),
    );
  }

  /** `POST /analysis-runs/{id}/results` */
  saveAnalysisResults(
    analysisRunId: string,
    body: unknown,
    idempotencyKey: string,
    expectedModel?: StoredRunModel | null,
  ): Promise<AnalysisResultsResponse> {
    return runWithReceipt(this.db, idempotencyKey, body, 200, async () =>
      analysisResultsResponseSchema.parse(
        await this.analyses.saveAnalysisResults(
          analysisRunId,
          parseRequest(analysisResultsRequestSchema, body),
          new Date().toISOString(),
          expectedModel ?? null,
        ),
      ),
    );
  }

  /** `POST /recommendation-runs` */
  createRecommendation(
    analysisRunId: string,
    idempotencyKey: string,
    preferencesMissing = false,
  ): Promise<RecommendationResponse> {
    const body = preferencesMissing
      ? { schemaVersion: 1, analysisRunId, preferencesMissing: true }
      : { schemaVersion: 1, analysisRunId };
    return runWithReceipt(this.db, idempotencyKey, body, 201, async () => {
      if (typeof analysisRunId !== "string") {
        throw new CareerStoreError(
          400,
          "BAD_REQUEST",
          "analysisRunId가 필요합니다.",
        );
      }
      return recommendationResponseSchema.parse(
        await this.recommendations.createRecommendation(
          analysisRunId,
          new Date().toISOString(),
          preferencesMissing,
        ),
      );
    });
  }

  /** 이 분석 실행의 추천이 저장 권유 문장을 냈는지 본다. */
  saveNudgeShown(analysisRunId: string): Promise<boolean> {
    return this.recommendations.isSaveNudgeShown(analysisRunId);
  }

  /** `GET /runs/{id}` */
  async getRun(
    runId: string,
  ): Promise<AnalysisQueueResponse | RecommendationResponse> {
    return z
      .union([analysisQueueResponseSchema, recommendationResponseSchema])
      .parse(await this.recommendations.getRun(runId));
  }

  /** `PUT /analysis-policy` */
  configureAnalysisPolicy(
    body: unknown,
    idempotencyKey: string,
  ): Promise<AnalysisPolicy> {
    return runWithReceipt(this.db, idempotencyKey, body, 200, async () =>
      analysisPolicySchema.parse(
        await this.policies.configurePolicy(
          parseRequest(analysisPolicySchema, body),
        ),
      ),
    );
  }

  /** `GET /analysis-policy` */
  async getAnalysisPolicy(): Promise<AnalysisPolicy> {
    return analysisPolicySchema.parse(await this.policies.getPolicy());
  }

  /** 사용자가 분석 정책을 정한 적이 있는지 알려 준다. 없으면 실행은 기본값을 쓴다. */
  hasAnalysisPolicy(): Promise<boolean> {
    return this.policies.hasPolicy();
  }

  /** `GET /company-preferences` */
  async listCompanyPreferences(): Promise<CompanyPreference[]> {
    return z
      .array(companyPreferenceSchema)
      .parse(await this.preferences.listCompanyPreferences());
  }

  /** `PUT /company-preferences/{companyKey}` */
  updateCompanyPreference(
    companyKey: string,
    body: unknown,
    idempotencyKey: string,
  ): Promise<CompanyPreference> {
    return runWithReceipt(this.db, idempotencyKey, body, 200, async () =>
      companyPreferenceSchema.parse(
        await this.preferences.updateCompanyPreference(
          companyKey,
          parseRequest(companyPreferenceUpdateSchema, body),
        ),
      ),
    );
  }

  /** `GET /exclusions` */
  async getExclusions(): Promise<PositionExclusion[]> {
    return z
      .array(positionExclusionSchema)
      .parse(await this.exclusions.listExclusions());
  }

  /** `PUT /exclusions`. 규칙 전체를 받은 목록으로 바꾸고 바뀐 뒤의 목록을 돌려준다. */
  replaceExclusions(
    body: unknown,
    idempotencyKey: string,
  ): Promise<PositionExclusion[]> {
    return runWithReceipt(this.db, idempotencyKey, body, 200, async () =>
      z
        .array(positionExclusionSchema)
        .parse(
          await this.exclusions.replaceExclusions(
            parseRequest(exclusionsRequestSchema, body),
          ),
        ),
    );
  }

  /** `PUT /company-tier-runs/{id}/evidence` */
  putCompanyEvidence(
    companyTierRunId: string,
    body: unknown,
    idempotencyKey: string,
  ): Promise<CompanyEvidenceSaveResponse> {
    return runWithReceipt(this.db, idempotencyKey, body, 200, async () =>
      companyEvidenceSaveResponseSchema.parse(
        await this.companyTiers.saveCompanyEvidence(
          companyTierRunId,
          parseRequest(companyEvidenceRequestSchema, body),
        ),
      ),
    );
  }

  /** `GET /companies/{companyKey}/evidence`. 아직 유효한 근거만 준다. */
  async getCompanyEvidence(
    companyKey: string,
  ): Promise<StoredCompanyEvidence[]> {
    return z
      .array(storedCompanyEvidenceSchema)
      .parse(await this.companyTiers.listValidCompanyEvidence(companyKey));
  }

  /** `GET /companies/{companyKey}/active-postings` */
  async getActiveCompanyPostings(
    companyKey: string,
  ): Promise<CompanyActivePosting[]> {
    return z
      .array(companyActivePostingSchema)
      .parse(await this.companyTiers.listActiveCompanyPostings(companyKey));
  }
}
