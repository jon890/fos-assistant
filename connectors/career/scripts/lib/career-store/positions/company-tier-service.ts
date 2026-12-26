import type { CareerDatabase } from "../database.ts";
import { CareerStoreError as ApiError } from "../errors.ts";
import { todaySeoulIsoDate } from "./seoul-date.ts";
import { inWriteTransaction, type DbClient } from "./client.ts";
import { PolicyRepository } from "./policy-repository.ts";
import {
  CompanyEvidenceRepository,
  type CompanyEvidenceRow,
} from "./company-evidence-repository.ts";
import { CollectionRepository } from "./collection-repository.ts";
import {
  CompanyTierRepository,
  type CompanyTierRunRow,
  type CompanyTierRunItemRow,
  type CompanyTierRunItemUpdate,
} from "./company-tier-repository.ts";
import {
  type AnalysisPolicy,
  type CompanyActivePosting,
  type CompanyEvidenceRequest,
  type CompanyEvidenceSaveResponse,
  type CompanyTierResultsRequest,
  type CompanyTierResultsResponse,
  type StoredCompanyEvidence,
  companyTierResultsResponseSchema,
} from "./schema.ts";
import type { StoredCompanyTierAssessment } from "./stored.ts";
import { COMPANY_TIER_LEASE_MS, dateOnlyAfterDays } from "./run-rules.ts";

/**
 * 열린 회사 tier 실행에 조사 근거와 평가 결과를 받는다.
 *
 * 쓰기는 하나의 transaction 안에서 실행 행을 먼저 잠근 뒤에 진행한다.
 */
export class CompanyTierService {
  private readonly policies = new PolicyRepository();
  private readonly evidence = new CompanyEvidenceRepository();
  private readonly collections = new CollectionRepository();
  private readonly companyTiers = new CompanyTierRepository();

  constructor(private readonly db: CareerDatabase) {}

  async listActiveCompanyPostings(
    companyKey: string,
  ): Promise<CompanyActivePosting[]> {
    return this.collections.listActiveCompanyPostings(companyKey, this.db);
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
}
