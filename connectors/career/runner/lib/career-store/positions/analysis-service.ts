import type { CareerDatabase } from "../database.ts";
import { CareerStoreError as ApiError } from "../errors.ts";
import { stableUuid } from "./hash.ts";
import { inWriteTransaction, type DbClient } from "./client.ts";
import { PolicyRepository } from "./policy-repository.ts";
import { CollectionRepository } from "./collection-repository.ts";
import { CompanyTierRepository } from "./company-tier-repository.ts";
import {
  AnalysisRepository,
  type AnalysisRunRow,
  type AnalysisRunItemRow,
  type AnalysisRunItemUpdate,
  type NewAnalysisRow,
} from "./analysis-repository.ts";
import {
  type AnalysisQueueResponse,
  type AnalysisResultsRequest,
  type AnalysisResultsResponse,
  analysisResultsResponseSchema,
} from "./schema.ts";
import {
  COMPANY_TIER_LEASE_MS,
  DEFAULT_ANALYSIS_CONTRACT_VERSION,
} from "./run-rules.ts";
import { isHigherTier } from "./model-tier.ts";
import { AnalysisQueueView } from "./analysis-queue-view.ts";
import {
  sameStoredRunModel,
  type RunModelSync,
  type StoredRunModel,
} from "./run-model.ts";

/**
 * 공고 분석 실행을 열고 그 결과를 받는다.
 *
 * 쓰기는 하나의 transaction 안에서 실행 행을 먼저 잠근 뒤에 진행한다.
 */
export class AnalysisService {
  private readonly policies = new PolicyRepository();
  private readonly collections = new CollectionRepository();
  private readonly companyTiers = new CompanyTierRepository();
  private readonly analyses = new AnalysisRepository();
  private readonly queueView = new AnalysisQueueView();

  constructor(private readonly db: CareerDatabase) {}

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
    /** 새로 만드는 실행에만 적는다. 이미 있는 실행의 모델은 여기서 고치지 않는다. */
    runModel: StoredRunModel | null = null,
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
        return this.queueView.response(tx, stored!.run, stored!.items, now);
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
        analyzedModel: runModel?.model ?? null,
        analyzedModelTier: runModel?.tier ?? null,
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
      return this.queueView.response(tx, run, stored!.items, now);
    });
  }

  /**
   * 아직 끝나지 않은 실행의 모델을 고친다.
   * 끝난 실행은 두지 않는다. 결과 틀을 다시 쓴 명령이 매번 호출한다.
   */
  async recordAnalysisRunModel(
    analysisRunId: string,
    model: StoredRunModel,
  ): Promise<void> {
    await inWriteTransaction(this.db, async (tx) => {
      const run = await this.requireOpenRun(analysisRunId, tx);
      if (!run) return;
      await this.analyses.updateAnalysisRunModel(
        analysisRunId,
        model.model,
        model.tier,
        tx,
      );
    });
  }

  /**
   * 반영 전에 실행 줄의 모델과 견준다. 끝난 실행은 고치지 않는다.
   * 아직 모델이 없으면 틀을 비우지 않게 `recorded` 만 돌린다.
   */
  async syncAnalysisRunModel(
    analysisRunId: string,
    model: StoredRunModel,
  ): Promise<RunModelSync> {
    return inWriteTransaction(this.db, async (tx) => {
      const run = await this.analyses.lockAnalysisRun(analysisRunId, tx);
      if (!run) {
        throw new ApiError(404, "NOT_FOUND", "분석 실행을 찾을 수 없습니다.");
      }
      if (run.status === "completed") return "finished";
      if (run.analyzedModel === null) {
        await this.analyses.updateAnalysisRunModel(
          analysisRunId,
          model.model,
          model.tier,
          tx,
        );
        return "recorded";
      }
      if (
        sameStoredRunModel(
          { model: run.analyzedModel, tier: run.analyzedModelTier },
          model,
        )
      ) {
        return "same";
      }
      await this.analyses.updateAnalysisRunModel(
        analysisRunId,
        model.model,
        model.tier,
        tx,
      );
      return "changed";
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
    /** 있으면 잠근 실행 줄과 다시 비교한다. 다르면 결과를 쓰지 않는다. */
    expectedModel: StoredRunModel | null = null,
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
      if (
        expectedModel &&
        run.status !== "completed" &&
        (run.analyzedModel === null ||
          !sameStoredRunModel(
            { model: run.analyzedModel, tier: run.analyzedModelTier },
            expectedModel,
          ))
      ) {
        throw new ApiError(
          409,
          "RUN_MODEL_CHANGED",
          "실행 모델이 바뀌어 결과를 반영하지 않습니다.",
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
   * 결과와 실패를 실행 항목에 반영한다.
   *
   * 같은 공고 version 에 같은 기준의 분석이 없으면 넣는다.
   * 있으면 이번 모델 단계가 더 높을 때만 새 줄을 넣고, 아니면 가장 늦은 줄을 잇는다.
   * 지난 줄은 고치거나 지우지 않는다. 새 분석의 만료일은 비운다.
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

    for (const result of request.results) {
      const item = byId.get(result.positionId)!;
      const existing = reusable.get(item.positionVersionId);
      const insert =
        existing === undefined ||
        isHigherTier(run.analyzedModelTier, existing.analyzedModelTier);
      const analysisId =
        existing !== undefined && !insert
          ? existing.analysisId
          : crypto.randomUUID();
      if (insert) {
        created.push({
          ...result,
          analysisId,
          positionVersionId: item.positionVersionId,
          candidateContextVersion: run.candidateContextVersion,
          contractVersion: run.contractVersion,
          createdByAnalysisRunId: run.analysisRunId,
          analyzedAt: now,
          validUntil: null,
          companyTierAtAnalysis: item.companyTier,
          analyzedModel: run.analyzedModel,
          analyzedModelTier: run.analyzedModelTier,
        });
      }
      const resultStatus = insert
        ? ("created" as const)
        : ("reused" as const);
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

  /** 끝난 실행은 undefined 다. 없으면 404 를 던진다. */
  private async requireOpenRun(
    analysisRunId: string,
    tx: DbClient,
  ): Promise<AnalysisRunRow | undefined> {
    const run = await this.analyses.lockAnalysisRun(analysisRunId, tx);
    if (!run) {
      throw new ApiError(404, "NOT_FOUND", "분석 실행을 찾을 수 없습니다.");
    }
    return run.status === "completed" ? undefined : run;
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
}
