import { formatSeoulIsoDate } from "../../date-format.ts";
import type { PostingCandidate } from "./posting-candidate.ts";
import { Sql, type SqlFragment } from "../database.ts";
import type { DbClient } from "./client.ts";
import {
  type RawRow,
  iso,
  nullableDateOnly,
  at,
  number,
  jsonValue,
} from "./rows.ts";
import type {
  AnalysisFailureCode,
  AnalysisUpdate,
  QueueAnalysisStatus,
} from "./schema.ts";
import {
  buildRelookPlan,
  parseStoredRelook,
  priorNewOnlyRunCount,
  relookedCountOnDate,
  relookStillOpen,
  type StoredRelook,
  type StoredRelookItem,
} from "./relook.ts";
import type { CompanyTierSource } from "./stored.ts";

export type PositionAnalysisRow = {
  positionId: string;
  contentHash: string;
  candidateContextVersion: string;
  contractVersion: number;
  validUntil: string | null;
  analyzedAt: string;
};

export type AnalysisRunSummaryRow = {
  analysisRunId: string;
  contractVersion: number;
  resultStatuses: Array<"pending" | "created" | "reused" | "failed">;
};

export type AnalysisRunRow = {
  analysisRunId: string;
  collectionRunId: string;
  candidateContextVersion: string;
  contractVersion: number;
  status: "pending" | "partial" | "completed";
  analyzedNowCount: number;
  createdAt: string;
  /** 결과 틀을 만든 모델. null 이면 아직 적지 않은 것이다. */
  analyzedModel: string | null;
  analyzedModelTier: string | null;
};

export type AnalysisRunItemRow = {
  positionId: string;
  positionVersionId: string;
  candidateId: string;
  contentHash: string;
  selectionOrder: number;
  analysisStatus: QueueAnalysisStatus;
  selectionReason: "priority" | "aging" | "overflow";
  companyTier: number;
  companyTierSource: CompanyTierSource;
  companyTierAssessmentId: string | null;
  resultStatus: "pending" | "created" | "reused" | "failed";
  analysisId: string | null;
  failureCode: AnalysisFailureCode | null;
  attemptCount: number;
  posting: PostingCandidate;
};

export type AnalysisCandidateRow = {
  positionId: string;
  positionVersionId: string;
  candidateId: string;
  contentHash: string;
  analysisStatus: QueueAnalysisStatus;
  companyTier: number;
  companyTierSource: CompanyTierSource;
  companyTierAssessmentId: string | null;
  posting: PostingCandidate;
};

/** 지금 기준의 분석을 고르는 기준이다. */
export type FreshAnalysisSpec = {
  candidateContextVersion: string;
  analysisContractVersion: number;
};

/** 분석 대기열을 고를 때 질의가 필요로 하는 값 전부. */
export type AnalysisQueueSpec = {
  collectionRunId: string;
  candidateContextVersion: string;
  analysisContractVersion: number;
  companyTierContractVersion: number;
  defaultCompanyTier: number;
  today: string;
  dailyAnalysisLimit: number;
  /** 모델이 고른 후보 id 의 순서다. 이 공고만 본다. */
  candidateOrder: string[];
};

export type AnalysisRunItemUpdate = {
  analysisRunId: string;
  positionId: string;
  resultStatus: "created" | "reused" | "failed";
  analysisId: string | null;
  failureCode: AnalysisFailureCode | null;
  completedAt: string;
};

/** `position_analyses` 한 행. 분석 본문은 요청이 보낸 값을 그대로 담는다. */
export type NewAnalysisRow = AnalysisUpdate & {
  analysisId: string;
  positionVersionId: string;
  candidateContextVersion: string;
  contractVersion: number;
  createdByAnalysisRunId: string;
  analyzedAt: string;
  validUntil: string | null;
  companyTierAtAnalysis: number;
  analyzedModel: string | null;
  analyzedModelTier: string | null;
};

/** 추천 순위에 실을 분석 하나. 본문은 저장한 값을 그대로 담는다. */
export type RecommendationAnalysisRow = {
  analysisId: string;
  positionId: string;
  decision: "recommend" | "consider" | "hold";
  fitScore: number;
  reason: string;
  details: unknown[];
  nextActions: string[];
  createdByAnalysisRunId: string | null;
  analyzedModel: string | null;
  analyzedAt: string;
};

function nullableText(value: unknown): string | null {
  return value === null || value === undefined ? null : String(value);
}

/** 공고 분석 실행과 분석(`position_analysis_run*`, `position_analyses`)을 읽고 쓴다. 쓰기 경로는 실행 행을 먼저 잠근다. */
export class AnalysisRepository {
  async listAnalysesForCollection(
    collectionRunId: string,
    client: DbClient,
  ): Promise<PositionAnalysisRow[]> {
    const rows = await client.queryRaw<RawRow[]>`
      SELECT pa.position_id, pv.content_hash, pa.candidate_context_version, pa.contract_version,
             pa.valid_until, pa.analyzed_at
      FROM position_analyses pa
      JOIN position_versions pv ON pv.position_version_id = pa.position_version_id
      JOIN position_collection_items pci
        ON pci.position_id = pa.position_id AND pci.run_id = ${collectionRunId}
      ORDER BY pa.analyzed_at
    `;
    return rows.map((row) => ({
      positionId: String(row.position_id),
      contentHash: String(row.content_hash),
      candidateContextVersion: String(row.candidate_context_version),
      contractVersion: number(row.contract_version),
      validUntil: nullableDateOnly(row.valid_until),
      analyzedAt: iso(row.analyzed_at),
    }));
  }

  async findAnalysisRunByCollection(
    collectionRunId: string,
    client: DbClient,
  ): Promise<AnalysisRunSummaryRow | undefined> {
    const rows = await client.queryRaw<RawRow[]>`
      SELECT analysis_run_id, contract_version FROM position_analysis_runs
      WHERE collection_run_id = ${collectionRunId}
    `;
    const row = rows[0];
    if (!row) return undefined;
    const analysisRunId = String(row.analysis_run_id);
    const items = await client.queryRaw<RawRow[]>`
      SELECT result_status FROM position_analysis_run_items
      WHERE analysis_run_id = ${analysisRunId} ORDER BY selection_order
    `;
    return {
      analysisRunId,
      contractVersion: number(row.contract_version),
      resultStatuses: items.map(
        (item) =>
          item.result_status as "pending" | "created" | "reused" | "failed",
      ),
    };
  }

  /**
   * 분석 실행 행을 잠그고 읽는다.
   *
   * 멱등 키가 다른 두 요청이 같은 실행에 동시에 오면 뒤의 것이 여기서 기다린다.
   * 이 잠금이 없으면 둘이 같은 대기 항목을 각자 읽고 서로의 결과를 덮어쓴다.
   */
  async lockAnalysisRun(
    analysisRunId: string,
    tx: DbClient,
  ): Promise<AnalysisRunRow | undefined> {
    const rows = await tx.queryRaw<RawRow[]>`
      SELECT analysis_run_id, collection_run_id, candidate_context_version, contract_version,
             status, analyzed_now_count, created_at, analyzed_model, analyzed_model_tier
      FROM position_analysis_runs WHERE analysis_run_id = ${analysisRunId}
    `;
    return rows[0] ? this.toAnalysisRun(rows[0]) : undefined;
  }

  private toAnalysisRun(row: RawRow): AnalysisRunRow {
    return {
      analysisRunId: String(row.analysis_run_id),
      collectionRunId: String(row.collection_run_id),
      candidateContextVersion: String(row.candidate_context_version),
      contractVersion: number(row.contract_version),
      status: row.status as "pending" | "partial" | "completed",
      analyzedNowCount: number(row.analyzed_now_count),
      createdAt: iso(row.created_at),
      analyzedModel: nullableText(row.analyzed_model),
      analyzedModelTier: nullableText(row.analyzed_model_tier),
    };
  }

  /** 실행과 그 항목을 함께 읽는다. 항목은 응답에 필요한 공고 본문까지 담는다. */
  async findAnalysisRunWithItems(
    analysisRunId: string,
    client: DbClient,
  ): Promise<{ run: AnalysisRunRow; items: AnalysisRunItemRow[] } | undefined> {
    const runRows = await client.queryRaw<RawRow[]>`
      SELECT analysis_run_id, collection_run_id, candidate_context_version, contract_version,
             status, analyzed_now_count, created_at, analyzed_model, analyzed_model_tier
      FROM position_analysis_runs WHERE analysis_run_id = ${analysisRunId}
    `;
    if (!runRows[0]) return undefined;
    const itemRows = await client.queryRaw<RawRow[]>`
      SELECT i.position_id, i.position_version_id, i.selection_order, i.analysis_status,
             i.selection_reason, i.company_tier, i.company_tier_source,
             i.company_tier_assessment_id, i.result_status, i.analysis_id, i.failure_code,
             i.attempt_count, pv.content_hash, pv.snapshot_json
      FROM position_analysis_run_items i
      JOIN position_versions pv ON pv.position_version_id = i.position_version_id
      WHERE i.analysis_run_id = ${analysisRunId}
      ORDER BY i.selection_order
    `;
    return {
      run: this.toAnalysisRun(runRows[0]),
      items: itemRows.map((row) => {
        const posting = jsonValue<PostingCandidate>(row.snapshot_json);
        return {
          positionId: String(row.position_id),
          positionVersionId: String(row.position_version_id),
          candidateId: posting.id,
          contentHash: String(row.content_hash),
          selectionOrder: number(row.selection_order),
          analysisStatus: row.analysis_status as QueueAnalysisStatus,
          selectionReason: row.selection_reason as
            | "priority"
            | "aging"
            | "overflow",
          companyTier: number(row.company_tier),
          companyTierSource: row.company_tier_source as CompanyTierSource,
          companyTierAssessmentId:
            row.company_tier_assessment_id === null
              ? null
              : String(row.company_tier_assessment_id),
          resultStatus: row.result_status as
            | "pending"
            | "created"
            | "reused"
            | "failed",
          analysisId: row.analysis_id === null ? null : String(row.analysis_id),
          failureCode: (row.failure_code ?? null) as AnalysisFailureCode | null,
          attemptCount: number(row.attempt_count),
          posting,
        };
      }),
    };
  }

  /**
   * 본문 부족으로 보류한 공고 version 을 고르는 조각이다.
   *
   * 본문을 판단한 결과(분석 성공이나 본문 부족) 가운데 마지막 것이 본문 부족인 version 이다.
   * 모델 호출 실패 같은 일시적인 실패는 본문을 판단한 것이 아니므로 보지 않는다.
   * 본문이나 파서가 바뀌어 읽은 내용이 달라지면 version 이 새로 생겨 저절로 풀린다.
   */
  private bodyMissingVersionsSql(): SqlFragment {
    return Sql.sql`
      SELECT judged.position_version_id FROM (
        SELECT position_version_id, failure_code,
               ROW_NUMBER() OVER (
                 PARTITION BY position_version_id ORDER BY completed_at DESC, rowid DESC
               ) AS recency
        FROM position_analysis_run_items
        WHERE result_status IN ('created', 'reused')
           OR (result_status = 'failed' AND failure_code = 'posting_body_missing')
      ) judged
      WHERE judged.recency = 1 AND judged.failure_code = 'posting_body_missing'
    `;
  }

  /** 이번 수집이 담은 공고 가운데 본문 부족으로 보류한 것을 읽는다. */
  async listBodyMissingPositionIds(
    collectionRunId: string,
    client: DbClient,
  ): Promise<Set<string>> {
    const rows = await client.queryRaw<RawRow[]>`
      SELECT position_id FROM position_collection_items
      WHERE run_id = ${collectionRunId}
        AND position_version_id IN (${this.bodyMissingVersionsSql()})
    `;
    return new Set(rows.map((row) => String(row.position_id)));
  }

  /** 분석 실행의 큐에 들었지만 실패로 끝난 공고를 읽는다. */
  async listFailedPositionIds(
    analysisRunId: string,
    client: DbClient,
  ): Promise<Set<string>> {
    const rows = await client.queryRaw<RawRow[]>`
      SELECT position_id FROM position_analysis_run_items
      WHERE analysis_run_id = ${analysisRunId} AND result_status = 'failed'
    `;
    return new Set(rows.map((row) => String(row.position_id)));
  }

  /**
   * 아직 분석이 필요한 공고를 회사 tier 와 함께 읽는 조각이다.
   *
   * 회사 tier 는 사람 override, 유효한 모델 평가, 정책 기본값 순으로 해결한다.
   * 그 순서를 `COALESCE` 와 `CASE` 로 표현해 애플리케이션이 다시 고르지 않게 한다.
   * 유효한 분석이 이미 있는 공고는 여기서 빠진다.
   * 본문 부족으로 보류한 version 도 여기서 빼야 그 자리를 다른 공고가 받는다.
   */
  private analysisCandidatesSql(spec: AnalysisQueueSpec): SqlFragment {
    return this.analysisCandidateRowsSql(
      spec,
      Sql.sql`
        pci.position_version_id NOT IN (${this.freshVersionsSql(spec)})
        AND pci.position_version_id NOT IN (${this.bodyMissingVersionsSql()})
        AND pci.position_version_id NOT IN (${this.previousBasisVersionsSql(spec)})
      `,
    );
  }

  /** 수집 공고에 회사 tier 를 붙여 읽는다. `where` 는 `pci` 조건을 이어 붙인다. */
  private analysisCandidateRowsSql(
    spec: AnalysisQueueSpec,
    where: SqlFragment,
  ): SqlFragment {
    return Sql.sql`
      SELECT p.position_id, pci.position_version_id, pv.content_hash, pv.snapshot_json,
             CASE
               WHEN NOT EXISTS (
                 SELECT 1 FROM position_analyses a WHERE a.position_id = p.position_id
               ) THEN 'new'
               WHEN NOT EXISTS (
                 SELECT 1 FROM position_analyses a
                 WHERE a.position_version_id = pci.position_version_id
               ) THEN 'changed'
               ELSE 'new'
             END AS analysis_status,
             COALESCE(pref.tier, valid.recommended_tier, ${spec.defaultCompanyTier})
               AS company_tier,
             CASE
               WHEN pref.tier IS NOT NULL AND pref.disposition <> 'benchmark' THEN 'manual'
               WHEN valid.recommended_tier IS NOT NULL THEN 'model'
               ELSE 'default'
             END AS company_tier_source,
             CASE
               WHEN pref.tier IS NULL AND valid.recommended_tier IS NOT NULL THEN valid.company_tier_assessment_id
               ELSE NULL
             END AS company_tier_assessment_id
      FROM position_collection_items pci
      JOIN positions p ON p.position_id = pci.position_id
      JOIN position_versions pv ON pv.position_version_id = pci.position_version_id
      LEFT JOIN company_preferences pref ON pref.company_key = p.company_key
      LEFT JOIN company_tier_assessments valid ON valid.company_tier_assessment_id = (
        SELECT a.company_tier_assessment_id
        FROM company_tier_assessments a
        WHERE a.company_key = p.company_key
          AND a.candidate_context_version = ${spec.candidateContextVersion}
          AND a.contract_version = ${spec.companyTierContractVersion}
          AND a.valid_until >= ${spec.today}
        ORDER BY a.assessed_at DESC, a.company_tier_assessment_id DESC
        LIMIT 1
      )
      WHERE pci.run_id = ${spec.collectionRunId}
        AND ${where}
    `;
  }

  /** 지금 기준과 계약의 분석이 있는 공고 version 이다. 날짜로 빼지 않는다. */
  private freshVersionsSql(spec: FreshAnalysisSpec): SqlFragment {
    return Sql.sql`
      SELECT position_version_id FROM position_analyses
      WHERE candidate_context_version = ${spec.candidateContextVersion}
        AND contract_version = ${spec.analysisContractVersion}
    `;
  }

  /**
   * 지금 기준 분석은 없고 다른 확정 선호 분석이 있는 판이다.
   * 이번만의 기준 실행은 이전 기준을 두지 않는다.
   */
  private previousBasisVersionsSql(spec: FreshAnalysisSpec): SqlFragment {
    if (!spec.candidateContextVersion.startsWith("position-preferences:")) {
      return Sql.sql`SELECT position_version_id FROM position_analyses WHERE 0`;
    }
    return Sql.sql`
      SELECT pa.position_version_id FROM position_analyses pa
      WHERE pa.contract_version = ${spec.analysisContractVersion}
        AND pa.candidate_context_version LIKE 'position-preferences:%'
        AND pa.candidate_context_version <> ${spec.candidateContextVersion}
        AND NOT EXISTS (
          SELECT 1 FROM position_analyses cur
          WHERE cur.position_version_id = pa.position_version_id
            AND cur.candidate_context_version = ${spec.candidateContextVersion}
            AND cur.contract_version = ${spec.analysisContractVersion}
        )
    `;
  }

  /** 이번 수집에 있고 유효한 분석이 있는 공고의 회사를 공고가 많은 순서로 읽는다. */
  async listAnalyzedCompanyKeys(
    collectionRunId: string,
    spec: FreshAnalysisSpec,
    client: DbClient,
  ): Promise<string[]> {
    const rows = await client.queryRaw<RawRow[]>`
      SELECT p.company_key
      FROM position_collection_items pci
      JOIN positions p ON p.position_id = pci.position_id
      WHERE pci.run_id = ${collectionRunId}
        AND pci.position_version_id IN (${this.freshVersionsSql(spec)})
      GROUP BY p.company_key
      ORDER BY COUNT(*) DESC, p.company_key ASC
    `;
    return rows.map((row) => String(row.company_key));
  }

  /**
   * 새로 분석하지 않을 공고 version 을 `postingVersionKey` 로 읽는다.
   *
   * `analysisCandidatesSql` 이 빼는 것과 같은 두 조각을 쓴다. 수집을 저장하기 전에도 부를 수 있다.
   */
  async listSettledVersionKeys(
    spec: FreshAnalysisSpec,
    client: DbClient,
  ): Promise<Set<string>> {
    const rows = await client.queryRaw<RawRow[]>`
      SELECT p.source_key, p.identity_hash, pv.content_hash
      FROM position_versions pv
      JOIN positions p ON p.position_id = pv.position_id
      WHERE pv.position_version_id IN (${this.freshVersionsSql(spec)})
         OR pv.position_version_id IN (${this.bodyMissingVersionsSql()})
         OR pv.position_version_id IN (${this.previousBasisVersionsSql(spec)})
    `;
    return new Set(
      rows.map(
        (row) =>
          `${String(row.source_key)}:${String(row.identity_hash)}#${String(row.content_hash)}`,
      ),
    );
  }

  /**
   * 분석 대기열을 고른다.
   *
   * 남은 다시 보기를 먼저 두고, 새 공고는 그 자리를 뺀 상한까지만 고른 순서대로 넣는다.
   * 순서가 비어도 저장한 다시 보기는 읽는다. 모자란 쪽을 다른 공고로 채우지 않는다.
   * 여기서 고른 차례가 곧 `selection_order` 다.
   */
  async selectAnalysisQueue(
    spec: AnalysisQueueSpec,
    tx: DbClient,
  ): Promise<AnalysisCandidateRow[]> {
    const cap = Math.max(0, Math.trunc(spec.dailyAnalysisLimit));
    const relook = (await this.relookCandidates(spec, tx)).slice(0, cap);
    const reserved = new Set(relook.map((candidate) => candidate.positionId));
    const room = cap - relook.length;
    const order = spec.candidateOrder;
    if (room === 0 || order.length === 0) return relook;
    const rows = await tx.queryRaw<RawRow[]>`
      SELECT * FROM (${this.analysisCandidatesSql(spec)}) c
      WHERE json_extract(c.snapshot_json, '$.id') IN (${Sql.join(order)})
    `;
    const picked = rows
      .map((row) => this.toAnalysisCandidate(row))
      .filter((candidate) => !reserved.has(candidate.positionId))
      .sort(
        (left, right) =>
          order.indexOf(left.candidateId) - order.indexOf(right.candidateId),
      )
      .slice(0, room);
    return [...picked, ...relook];
  }

  /**
   * 수집할 때 적어 둔 다시 보기에서, 그 사이 다른 실행이 끝낸 공고만 뺀다.
   * 모델 상향의 낮은 단계 줄은 끝이 아니다. 빠진 자리는 다른 공고로 채우지 않는다.
   */
  private async relookCandidates(
    spec: AnalysisQueueSpec,
    tx: DbClient,
  ): Promise<AnalysisCandidateRow[]> {
    const stored = await this.readStoredRelook(spec.collectionRunId, tx);
    if (stored.items.length === 0) return [];
    const current = await tx.queryRaw<RawRow[]>`
      SELECT position_version_id, analyzed_at, analyzed_model_tier
      FROM position_analyses
      WHERE candidate_context_version = ${spec.candidateContextVersion}
        AND contract_version = ${spec.analysisContractVersion}
        AND position_version_id IN (${Sql.join(stored.items.map((item) => item.positionVersionId))})
    `;
    const analyzedAt = new Map<
      string,
      Array<{ analyzedAt: string; tier: string | null }>
    >();
    for (const row of current) {
      const versionId = String(row.position_version_id);
      const times = analyzedAt.get(versionId) ?? [];
      times.push({
        analyzedAt: iso(row.analyzed_at),
        tier:
          row.analyzed_model_tier === null
            ? null
            : String(row.analyzed_model_tier),
      });
      analyzedAt.set(versionId, times);
    }
    const remain = stored.items.filter((item) =>
      relookStillOpen(
        { ...item, targetTier: stored.targetTier },
        analyzedAt.get(item.positionVersionId) ?? [],
      ),
    );
    if (remain.length === 0) return [];
    const rows = await tx.queryRaw<RawRow[]>`
      SELECT * FROM (${this.analysisCandidateRowsSql(
        spec,
        Sql.sql`pci.position_version_id IN (${Sql.join(remain.map((item) => item.positionVersionId))})
          AND pci.position_version_id NOT IN (${this.bodyMissingVersionsSql()})
          AND NOT (p.lifecycle = 'not_seen' AND p.detail_asked_at IS NOT NULL)`,
      )}) c
    `;
    const kindByVersion = new Map(
      remain.map((item) => [item.positionVersionId, item.kind] as const),
    );
    const order = remain.map((item) => item.positionVersionId);
    return rows
      .map((row) => {
        const candidate = this.toAnalysisCandidate(row);
        const kind = kindByVersion.get(candidate.positionVersionId);
        return kind ? { ...candidate, analysisStatus: kind } : candidate;
      })
      .sort(
        (left, right) =>
          order.indexOf(left.positionVersionId) -
          order.indexOf(right.positionVersionId),
      );
  }

  /**
   * 이번 수집의 다시 보기를 고른다. 호출한 쪽이 수집 행에 적는다.
   * 견준 단계는 이 결과의 `kind` 로 고정되고, 멱등 본문에는 넣지 않는다.
   */
  async planRelook(
    input: {
      collectionRunId: string;
      candidateContextVersion: string;
      analysisContractVersion: number;
      cap: number;
      candidateOrder: string[];
      currentTier: string | null;
      collectedAt: string;
    },
    tx: DbClient,
  ): Promise<StoredRelook> {
    const spec: FreshAnalysisSpec = {
      candidateContextVersion: input.candidateContextVersion,
      analysisContractVersion: input.analysisContractVersion,
    };
    const analyses = await tx.queryRaw<RawRow[]>`
      SELECT pa.position_id, pci.position_version_id, p.company_key,
             json_extract(pv.snapshot_json, '$.id') AS candidate_id,
             pa.candidate_context_version, pa.decision, pa.fit_score,
             pa.analyzed_at, pa.analyzed_model_tier
      FROM position_collection_items pci
      JOIN positions p ON p.position_id = pci.position_id
      JOIN position_versions pv ON pv.position_version_id = pci.position_version_id
      JOIN position_analyses pa
        ON pa.position_version_id = pci.position_version_id
       AND pa.contract_version = ${input.analysisContractVersion}
      WHERE pci.run_id = ${input.collectionRunId}
        AND pci.position_version_id NOT IN (${this.bodyMissingVersionsSql()})
      ORDER BY pa.analyzed_at ASC, pa.analysis_id ASC
    `;
    const failures = await tx.queryRaw<RawRow[]>`
      SELECT i.position_id, SUM(i.attempt_count) AS failures
      FROM position_analysis_run_items i
      JOIN position_analysis_runs r ON r.analysis_run_id = i.analysis_run_id
      WHERE r.candidate_context_version = ${input.candidateContextVersion}
        AND i.result_status = 'failed'
      GROUP BY i.position_id
    `;
    const earlier = await tx.queryRaw<RawRow[]>`
      SELECT c.collected_at, c.relook_json,
        (
          SELECT COUNT(*) FROM position_analysis_run_items i
          JOIN position_analysis_runs a ON a.analysis_run_id = i.analysis_run_id
          WHERE a.collection_run_id = c.run_id
            AND i.result_status IN ('created', 'reused', 'failed')
        ) AS analyzed_new,
        (
          SELECT COUNT(*) FROM position_analysis_run_items i
          JOIN position_analysis_runs a ON a.analysis_run_id = i.analysis_run_id
          WHERE a.collection_run_id = c.run_id
            AND i.analysis_status IN ('previous_basis', 'model_upgrade')
            AND i.result_status IN ('created', 'reused', 'failed')
        ) AS relooked
      FROM position_collection_runs c
      WHERE c.run_id <> ${input.collectionRunId} AND c.relook_json IS NOT NULL
      ORDER BY c.collected_at DESC
    `;
    const open = await tx.queryRaw<RawRow[]>`
      SELECT json_extract(pv.snapshot_json, '$.id') AS candidate_id
      FROM position_collection_items pci
      JOIN position_versions pv ON pv.position_version_id = pci.position_version_id
      WHERE pci.run_id = ${input.collectionRunId}
        AND pci.position_version_id NOT IN (${this.freshVersionsSql(spec)})
        AND pci.position_version_id NOT IN (${this.bodyMissingVersionsSql()})
    `;
    const history = earlier.map((row) => {
      const parsed = parseStoredRelook(
        row.relook_json === null ? null : String(row.relook_json),
      );
      return {
        basis: parsed?.basis ?? "unknown",
        itemCount: parsed?.items.length ?? 1,
        analyzedNew: number(row.analyzed_new) > 0,
        relookedCount: number(row.relooked),
        day: formatSeoulIsoDate(iso(row.collected_at)),
      };
    });
    const plan = buildRelookPlan({
      rows: analyses.map((row) => ({
        positionId: String(row.position_id),
        positionVersionId: String(row.position_version_id),
        companyKey: String(row.company_key),
        candidateId: String(row.candidate_id),
        contextVersion: String(row.candidate_context_version),
        decision: row.decision as StoredRelookItem["decision"],
        fitScore: number(row.fit_score),
        analyzedAt: iso(row.analyzed_at),
        analyzedModelTier:
          row.analyzed_model_tier === null
            ? null
            : String(row.analyzed_model_tier),
      })),
      currentContextVersion: input.candidateContextVersion,
      currentTier: input.currentTier,
      failuresByPosition: new Map(
        failures.map((row) => [String(row.position_id), number(row.failures)]),
      ),
      cap: input.cap,
      candidateOrder: input.candidateOrder,
      newCandidateIds: new Set(open.map((row) => String(row.candidate_id))),
      alreadyRelookedToday: relookedCountOnDate(
        history,
        formatSeoulIsoDate(input.collectedAt),
      ),
      priorNewOnlyRuns: priorNewOnlyRunCount(history),
    });
    return plan.stored;
  }

  private async readStoredRelook(
    collectionRunId: string,
    client: DbClient,
  ): Promise<{ items: StoredRelookItem[]; targetTier: string | null }> {
    const rows = await client.queryRaw<RawRow[]>`
      SELECT relook_json FROM position_collection_runs WHERE run_id = ${collectionRunId}
    `;
    const body = rows[0]?.relook_json;
    const parsed = parseStoredRelook(
      body === null || body === undefined ? null : String(body),
    );
    return {
      items: parsed?.items ?? [],
      targetTier: parsed?.targetTier ?? null,
    };
  }

  private toAnalysisCandidate(row: RawRow): AnalysisCandidateRow {
    const posting = jsonValue<PostingCandidate>(row.snapshot_json);
    return {
      positionId: String(row.position_id),
      positionVersionId: String(row.position_version_id),
      candidateId: posting.id,
      contentHash: String(row.content_hash),
      analysisStatus: row.analysis_status as QueueAnalysisStatus,
      companyTier: number(row.company_tier),
      companyTierSource: row.company_tier_source as CompanyTierSource,
      companyTierAssessmentId:
        row.company_tier_assessment_id === null
          ? null
          : String(row.company_tier_assessment_id),
      posting,
    };
  }

  /**
   * 이미 만들어진 분석을 공고 version 별로 찾는다.
   *
   * 같은 공고 version 과 같은 기준에 여러 줄이 있으면 가장 늦은 줄을 쓴다.
   * 반영은 이 줄이 없거나 이번 단계가 더 높을 때만 새 줄을 넣는다.
   */
  async findAnalysesForVersions(
    positionVersionIds: string[],
    candidateContextVersion: string,
    contractVersion: number,
    client: DbClient,
  ): Promise<
    Map<string, { analysisId: string; analyzedModelTier: string | null }>
  > {
    if (positionVersionIds.length === 0) return new Map();
    const rows = await client.queryRaw<RawRow[]>`
      SELECT position_version_id, analysis_id, analyzed_model_tier FROM position_analyses
      WHERE position_version_id IN (${Sql.join(positionVersionIds)})
        AND candidate_context_version = ${candidateContextVersion}
        AND contract_version = ${contractVersion}
      ORDER BY analyzed_at ASC, analysis_id ASC
    `;
    return new Map(
      rows.map((row) => [
        String(row.position_version_id),
        {
          analysisId: String(row.analysis_id),
          analyzedModelTier: nullableText(row.analyzed_model_tier),
        },
      ]),
    );
  }

  async insertAnalysisRun(
    run: AnalysisRunRow,
    completedAt: string | null,
    candidates: AnalysisCandidateRow[],
    tx: DbClient,
  ): Promise<void> {
    await tx.executeRaw`
      INSERT INTO position_analysis_runs
        (analysis_run_id, collection_run_id, candidate_context_version, contract_version,
         status, analyzed_now_count, created_at, completed_at, analyzed_model, analyzed_model_tier)
      VALUES (${run.analysisRunId}, ${run.collectionRunId}, ${run.candidateContextVersion},
              ${run.contractVersion}, ${run.status}, ${run.analyzedNowCount},
              ${at(run.createdAt)}, ${completedAt === null ? null : at(completedAt)},
              ${run.analyzedModel}, ${run.analyzedModelTier})
    `;
    for (const [index, candidate] of candidates.entries()) {
      await tx.executeRaw`
        INSERT INTO position_analysis_run_items
          (analysis_run_id, position_id, position_version_id, selection_order, analysis_status,
           selection_reason, company_tier, company_tier_source, company_tier_assessment_id,
           result_status, analysis_id, failure_code, attempt_count, completed_at)
        VALUES (${run.analysisRunId}, ${candidate.positionId}, ${candidate.positionVersionId},
                ${index + 1}, ${candidate.analysisStatus}, 'priority',
                ${candidate.companyTier}, ${candidate.companyTierSource},
                ${candidate.companyTierAssessmentId}, 'pending', NULL, NULL, 0, NULL)
      `;
    }
  }

  /** 분석은 더하기만 한다. 과거 행을 고치거나 지우지 않는다. */
  async insertAnalyses(rows: NewAnalysisRow[], tx: DbClient): Promise<void> {
    for (const analysis of rows) {
      await tx.executeRaw`
        INSERT INTO position_analyses
          (analysis_id, position_id, position_version_id, candidate_context_version,
           contract_version, created_by_analysis_run_id, analyzed_at, valid_until,
           company_tier_at_analysis, decision, fit_score, role_fit, scope_upside,
           company_opportunity, constraints_score, reason, details_json, next_actions_json,
           analyzed_model, analyzed_model_tier)
        VALUES (${analysis.analysisId}, ${analysis.positionId}, ${analysis.positionVersionId},
                ${analysis.candidateContextVersion}, ${analysis.contractVersion},
                ${analysis.createdByAnalysisRunId}, ${at(analysis.analyzedAt)},
                ${analysis.validUntil}, ${analysis.companyTierAtAnalysis}, ${analysis.decision},
                ${analysis.fitScore}, ${analysis.scoreBreakdown.roleFit},
                ${analysis.scoreBreakdown.scopeUpside},
                ${analysis.scoreBreakdown.companyOpportunity},
                ${analysis.scoreBreakdown.constraints}, ${analysis.reason},
                ${JSON.stringify(analysis.details)}, ${JSON.stringify(analysis.nextActions)},
                ${analysis.analyzedModel}, ${analysis.analyzedModelTier})
      `;
    }
  }

  async updateAnalysisRunItems(
    updates: AnalysisRunItemUpdate[],
    tx: DbClient,
  ): Promise<void> {
    for (const update of updates) {
      await tx.executeRaw`
        UPDATE position_analysis_run_items
        SET result_status = ${update.resultStatus}, analysis_id = ${update.analysisId},
            failure_code = ${update.failureCode}, attempt_count = attempt_count + 1,
            completed_at = ${at(update.completedAt)}
        WHERE analysis_run_id = ${update.analysisRunId} AND position_id = ${update.positionId}
      `;
    }
  }

  /** 결과 틀을 만든 모델을 실행 줄에 적는다. 분석 행은 고치지 않는다. */
  async updateAnalysisRunModel(
    analysisRunId: string,
    model: string,
    tier: string | null,
    tx: DbClient,
  ): Promise<void> {
    await tx.executeRaw`
      UPDATE position_analysis_runs
      SET analyzed_model = ${model}, analyzed_model_tier = ${tier}
      WHERE analysis_run_id = ${analysisRunId}
    `;
  }

  async updateAnalysisRunStatus(
    analysisRunId: string,
    status: "partial" | "completed",
    analyzedNowCount: number,
    completedAt: string,
    tx: DbClient,
  ): Promise<void> {
    await tx.executeRaw`
      UPDATE position_analysis_runs
      SET status = ${status}, analyzed_now_count = ${analyzedNowCount},
          completed_at = ${at(completedAt)}
      WHERE analysis_run_id = ${analysisRunId}
    `;
  }

  /**
   * 이번 수집이 담은 version 에 붙은 지금 기준의 분석을 공고마다 하나씩 읽는다.
   *
   * 같은 조건에 여러 분석이 있으면 가장 늦게 분석한 것을 쓴다.
   */
  async findFreshAnalyses(
    collectionRunId: string,
    candidateContextVersion: string,
    contractVersion: number,
    client: DbClient,
  ): Promise<Map<string, RecommendationAnalysisRow>> {
    const rows = await client.queryRaw<RawRow[]>`
      SELECT pa.analysis_id, pa.position_id, pa.decision, pa.fit_score, pa.reason,
             pa.details_json, pa.next_actions_json, pa.created_by_analysis_run_id,
             pa.analyzed_model, pa.analyzed_at
      FROM position_collection_items pci
      JOIN position_analyses pa ON pa.position_version_id = pci.position_version_id
      WHERE pci.run_id = ${collectionRunId}
        AND pa.candidate_context_version = ${candidateContextVersion}
        AND pa.contract_version = ${contractVersion}
      ORDER BY pa.analyzed_at ASC, pa.analysis_id ASC
    `;
    const latest = new Map<string, RecommendationAnalysisRow>();
    for (const row of rows) {
      latest.set(String(row.position_id), {
        analysisId: String(row.analysis_id),
        positionId: String(row.position_id),
        decision: row.decision as "recommend" | "consider" | "hold",
        fitScore: number(row.fit_score),
        reason: String(row.reason),
        details: jsonValue<unknown[]>(row.details_json),
        nextActions: jsonValue<string[]>(row.next_actions_json),
        createdByAnalysisRunId:
          row.created_by_analysis_run_id === null
            ? null
            : String(row.created_by_analysis_run_id),
        analyzedModel: nullableText(row.analyzed_model),
        analyzedAt: iso(row.analyzed_at),
      });
    }
    return latest;
  }

  /**
   * 지금 기준 분석이 없는 판의, 다른 확정 선호 분석 가운데 가장 늦은 줄이다.
   * 이번만의 기준 실행은 빈 맵을 돌려준다.
   */
  async findPreviousBasisAnalyses(
    collectionRunId: string,
    candidateContextVersion: string,
    contractVersion: number,
    client: DbClient,
  ): Promise<
    Map<
      string,
      {
        analysisId: string;
        positionId: string;
        decision: "recommend" | "consider" | "hold";
        fitScore: number;
        companyTierAtAnalysis: number;
        analyzedModel: string | null;
        analyzedAt: string;
      }
    >
  > {
    const latest = new Map<
      string,
      {
        analysisId: string;
        positionId: string;
        decision: "recommend" | "consider" | "hold";
        fitScore: number;
        companyTierAtAnalysis: number;
        analyzedModel: string | null;
        analyzedAt: string;
      }
    >();
    if (!candidateContextVersion.startsWith("position-preferences:")) {
      return latest;
    }
    const rows = await client.queryRaw<RawRow[]>`
      SELECT pa.analysis_id, pa.position_id, pa.decision, pa.fit_score,
             pa.company_tier_at_analysis, pa.analyzed_model, pa.analyzed_at
      FROM position_collection_items pci
      JOIN position_analyses pa ON pa.position_version_id = pci.position_version_id
      WHERE pci.run_id = ${collectionRunId}
        AND pa.contract_version = ${contractVersion}
        AND pa.candidate_context_version LIKE 'position-preferences:%'
        AND pa.candidate_context_version <> ${candidateContextVersion}
        AND NOT EXISTS (
          SELECT 1 FROM position_analyses cur
          WHERE cur.position_version_id = pa.position_version_id
            AND cur.candidate_context_version = ${candidateContextVersion}
            AND cur.contract_version = ${contractVersion}
        )
      ORDER BY pa.analyzed_at ASC, pa.analysis_id ASC
    `;
    for (const row of rows) {
      latest.set(String(row.position_id), {
        analysisId: String(row.analysis_id),
        positionId: String(row.position_id),
        decision: row.decision as "recommend" | "consider" | "hold",
        fitScore: number(row.fit_score),
        companyTierAtAnalysis: number(row.company_tier_at_analysis),
        analyzedModel: nullableText(row.analyzed_model),
        analyzedAt: iso(row.analyzed_at),
      });
    }
    return latest;
  }
}
