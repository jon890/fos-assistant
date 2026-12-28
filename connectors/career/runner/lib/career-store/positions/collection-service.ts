import type { PostingCandidate } from "./posting-candidate.ts";
import type { CareerDatabase } from "../database.ts";
import { formatSeoulIsoDate } from "../../date-format.ts";
import {
  companyKey,
  positionContentHash,
  positionIdentity,
  stableUuid,
} from "./hash.ts";
import { inWriteTransaction, type DbClient } from "./client.ts";
import { PolicyRepository } from "./policy-repository.ts";
import { PreferenceRepository } from "./preference-repository.ts";
import {
  CollectionRepository,
  type CollectionPositionRow,
  type UpsertedPosition,
} from "./collection-repository.ts";
import {
  CompanyTierRepository,
  type CompanyTierRunRow,
} from "./company-tier-repository.ts";
import { AnalysisRepository } from "./analysis-repository.ts";
import {
  type AnalysisPolicy,
  type CollectionRequest,
  type CompanyTierQueueResponse,
  type PositionPreparationResponse,
  companyTierQueueResponseSchema,
  positionPreparationResponseSchema,
} from "./schema.ts";
import {
  COMPANY_TIER_LEASE_MS,
  DEFAULT_ANALYSIS_CONTRACT_VERSION,
} from "./run-rules.ts";
import { AnalysisQueueView } from "./analysis-queue-view.ts";

type WantedRecheckScope = {
  excludedIdentityHashes: string[];
  dailyLimit: number;
};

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

/**
 * 수집한 공고를 저장하고 그 수집의 회사 tier 대기열을 연다.
 *
 * 공고, 진단, 회사 tier 실행을 transaction 하나로 쓰고 그 대기열로 응답하므로 한 서비스에 둔다.
 * 열린 대기열에 근거와 결과를 받는 일은 `CompanyTierService` 가 한다.
 */
export class CollectionService {
  private readonly policies = new PolicyRepository();
  private readonly preferences = new PreferenceRepository();
  private readonly collections = new CollectionRepository();
  private readonly companyTiers = new CompanyTierRepository();
  private readonly analyses = new AnalysisRepository();
  private readonly queueView = new AnalysisQueueView();

  constructor(private readonly db: CareerDatabase) {}

  /**
   * 이번 기준으로 새로 분석할 수 있는 공고의 후보 id 를 받은 순서대로 돌려준다.
   *
   * 유효한 분석이 있거나 본문 부족으로 보류한 공고, 제외하거나 비교만 하는 회사의 공고는 뺀다.
   * 모델이 이런 공고를 골라도 대기열에 들지 않아, 고를 수 있는 건수만 줄기 때문이다.
   */
  async listAnalyzableCandidateIds(
    postings: PostingCandidate[],
    candidateContextVersion: string,
  ): Promise<string[]> {
    return inWriteTransaction(this.db, async (tx) => {
      const settled = await this.analyses.listSettledVersionKeys(
        {
          candidateContextVersion,
          analysisContractVersion: DEFAULT_ANALYSIS_CONTRACT_VERSION,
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
    /** 이번 실행의 모델 단계. 다시 보기 몫을 고를 때만 쓰고 멱등 본문에는 넣지 않는다. */
    currentTier: string | null = null,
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
      const relook = await this.analyses.planRelook(
        {
          collectionRunId,
          candidateContextVersion: contextVersion,
          analysisContractVersion: DEFAULT_ANALYSIS_CONTRACT_VERSION,
          cap: policy.dailyAnalysisLimit,
          candidateOrder: request.candidateOrder,
          currentTier,
          collectedAt,
        },
        tx,
      );
      await this.collections.writeRelook(
        collectionRunId,
        JSON.stringify(relook),
        tx,
      );

      const run = await this.openCompanyTierRun(
        request,
        policy,
        contextVersion,
        now,
        relook.items.map((item) => item.companyKey),
        tx,
      );
      return this.preparationResponse(tx, contextVersion, run, now);
    });
  }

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
    const positionIds = upserted.map((entry) => entry.positionId);
    // 상세 마감을 먼저 반영해 목록 누락과 구분한다.
    for (const diagnostic of request.pool.sourceDiagnostics) {
      const ended = diagnostic.endedIdentityHashes ?? [];
      if (ended.length === 0) continue;
      await this.collections.markIdentitiesNotSeen(
        diagnostic.source,
        ended,
        request.pool.collectedAt,
        tx,
      );
    }
    await this.collections.markMissingPositionsNotSeen(
      request.pool.sourceDiagnostics
        .filter(
          (diagnostic) =>
            diagnostic.status === "ok" &&
            diagnostic.listComplete !== false &&
            diagnostic.listedIdentityHashes === undefined,
        )
        .map((diagnostic) => diagnostic.source),
      { positionIds },
      tx,
    );
    for (const diagnostic of request.pool.sourceDiagnostics) {
      if (
        diagnostic.status !== "failed" &&
        diagnostic.listedIdentityHashes?.length
      ) {
        await this.collections.markMissingPositionsNotSeen(
          [diagnostic.source],
          { positionIds, identityHashes: diagnostic.listedIdentityHashes },
          tx,
        );
      }
    }
    return upserted;
  }

  /** 이번 목록에 없는 공고 한 건과 상세를 부를 횟수를 함께 확보한다. */
  async reserveWantedRecheck(
    input: WantedRecheckScope,
    askedAt: string,
  ): Promise<string | undefined> {
    const day = formatSeoulIsoDate(askedAt);
    return inWriteTransaction(this.db, async (tx) => {
      const [identity] = await this.collections.listWantedRecheckIdentities(
        day,
        input.excludedIdentityHashes,
        1,
        tx,
      );
      if (!identity) return undefined;
      const reserved = await this.collections.reserveWantedRecheck(
        day,
        identity,
        askedAt,
        input.dailyLimit,
        tx,
      );
      return reserved ? identity : undefined;
    });
  }

  async countRemainingWantedRechecks(
    input: WantedRecheckScope,
    now: string,
  ): Promise<number> {
    const day = formatSeoulIsoDate(now);
    return inWriteTransaction(this.db, async (tx) => {
      const remaining = await this.collections.wantedRecheckRemaining(
        day,
        input.dailyLimit,
        tx,
      );
      const identities = await this.collections.listWantedRecheckIdentities(
        day,
        input.excludedIdentityHashes,
        remaining,
        tx,
      );
      return identities.length;
    });
  }

  async applyWantedDetailResult(
    identity: string,
    askedAt: string,
    result: "active" | "ended",
  ): Promise<void> {
    await inWriteTransaction(this.db, (tx) =>
      this.collections.applyWantedDetailResult(identity, askedAt, result, tx),
    );
  }

  private async openCompanyTierRun(
    request: CollectionRequest,
    policy: AnalysisPolicy,
    contextVersion: string,
    now: string,
    relookCompanyKeys: string[],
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
      },
      tx,
    );
    const selected = await this.companyTiers.selectCompanyTierQueue(
      request.pool.collectionRunId,
      contextVersion,
      request.companyTierContractVersion,
      now.slice(0, 10),
      policy.dailyCompanyTierLimit,
      [
        ...new Set([
          ...companyOrderOf(request),
          ...relookCompanyKeys,
          ...analyzedCompanies,
        ]),
      ],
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
   * 수집 응답을 조립한다.
   *
   * 분석 계약 버전은 언제나 `DEFAULT_ANALYSIS_CONTRACT_VERSION` 이다.
   * `position_collection_runs` 에 요청이 보낸 값을 담는 열이 없어 되읽을 수 없고,
   * 첫 호출과 재호출이 다른 값을 쓰면 같은 본문이 다른 응답을 낸다.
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
      summary: await this.queueView.summary(
        tx,
        run.collectionRunId,
        positions,
        contextVersion,
        DEFAULT_ANALYSIS_CONTRACT_VERSION,
      ),
    });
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
}
