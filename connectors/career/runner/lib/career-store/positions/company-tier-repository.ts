import { Sql } from "../database.ts";
import type { DbClient } from "./client.ts";
import { type RawRow, iso, dateOnly, at, number, jsonValue } from "./rows.ts";
import type {
  CompanyTierFailureCode,
  StoredCompanyTierAssessment,
} from "./stored.ts";

export type CompanyTierRunRow = {
  companyTierRunId: string;
  collectionRunId: string;
  candidateContextVersion: string;
  contractVersion: number;
  status: "pending" | "partial" | "completed";
  assessedNowCount: number;
  createdAt: string;
};

export type CompanyTierRunItemRow = {
  companyKey: string;
  companyName: string;
  selectionOrder: number;
  assessmentStatus: "new" | "stale";
  selectionReason: "discovery" | "refresh";
  priorTier: number | null;
  activePositionCount: number;
  resultStatus: "pending" | "created" | "reused" | "failed";
  companyTierAssessmentId: string | null;
  failureCode: CompanyTierFailureCode | null;
  attemptCount: number;
};

export type QueuedCompanyRow = {
  companyKey: string;
  companyName: string;
  activePositionCount: number;
  assessmentStatus: "new" | "stale";
  priorTier: number | null;
  priorReason: string | null;
  priorValidUntil: string | null;
};

export type CompanyTierRunItemUpdate = {
  companyTierRunId: string;
  companyKey: string;
  resultStatus: "created" | "reused" | "failed";
  companyTierAssessmentId: string | null;
  failureCode: CompanyTierFailureCode | null;
  completedAt: string;
};

/** 회사 tier 실행과 평가(`company_tier_assessment*`)를 읽고 쓴다. 쓰기 경로는 실행 행을 먼저 잠근다. */
export class CompanyTierRepository {
  async findCompanyTierRunByCollectionRun(
    collectionRunId: string,
    client: DbClient,
  ): Promise<CompanyTierRunRow | undefined> {
    const rows = await client.queryRaw<RawRow[]>`
      SELECT company_tier_run_id, collection_run_id, candidate_context_version, contract_version,
             status, assessed_now_count, created_at
      FROM company_tier_assessment_runs WHERE collection_run_id = ${collectionRunId}
    `;
    return rows[0] ? this.toCompanyTierRun(rows[0]) : undefined;
  }

  /**
   * 회사 tier 실행 행을 잠그고 읽는다.
   *
   * 멱등 키가 다른 두 요청이 같은 실행에 동시에 오면 뒤의 것이 여기서 기다린다.
   * 이 잠금이 없으면 둘이 같은 대기 항목을 각자 읽고 서로의 결과를 덮어쓴다.
   */
  async lockCompanyTierRun(
    companyTierRunId: string,
    tx: DbClient,
  ): Promise<CompanyTierRunRow | undefined> {
    const rows = await tx.queryRaw<RawRow[]>`
      SELECT company_tier_run_id, collection_run_id, candidate_context_version, contract_version,
             status, assessed_now_count, created_at
      FROM company_tier_assessment_runs WHERE company_tier_run_id = ${companyTierRunId}
    `;
    return rows[0] ? this.toCompanyTierRun(rows[0]) : undefined;
  }

  private toCompanyTierRun(row: RawRow): CompanyTierRunRow {
    return {
      companyTierRunId: String(row.company_tier_run_id),
      collectionRunId: String(row.collection_run_id),
      candidateContextVersion: String(row.candidate_context_version),
      contractVersion: number(row.contract_version),
      status: row.status as "pending" | "partial" | "completed",
      assessedNowCount: number(row.assessed_now_count),
      createdAt: iso(row.created_at),
    };
  }

  async listCompanyTierRunItems(
    companyTierRunId: string,
    client: DbClient,
  ): Promise<CompanyTierRunItemRow[]> {
    const rows = await client.queryRaw<RawRow[]>`
      SELECT company_key, company_name, selection_order, assessment_status, selection_reason,
             prior_tier, active_position_count, result_status, company_tier_assessment_id,
             failure_code, attempt_count
      FROM company_tier_assessment_run_items
      WHERE company_tier_run_id = ${companyTierRunId} ORDER BY selection_order
    `;
    return rows.map((row) => ({
      companyKey: String(row.company_key),
      companyName: String(row.company_name),
      selectionOrder: number(row.selection_order),
      assessmentStatus: row.assessment_status as "new" | "stale",
      selectionReason: row.selection_reason as "discovery" | "refresh",
      priorTier: row.prior_tier === null ? null : number(row.prior_tier),
      activePositionCount: number(row.active_position_count),
      resultStatus: row.result_status as
        | "pending"
        | "created"
        | "reused"
        | "failed",
      companyTierAssessmentId:
        row.company_tier_assessment_id === null
          ? null
          : String(row.company_tier_assessment_id),
      failureCode: (row.failure_code ?? null) as CompanyTierFailureCode | null,
      attemptCount: number(row.attempt_count),
    }));
  }

  /**
   * 임차권이 끝난 처리 중 표시를 회수한다.
   *
   * 2시간이 지나도록 결과가 오지 않은 항목은 `lease_expired` 로 닫고 실행을 마감한다.
   * 회수하지 않으면 그 회사가 다음 수집에서도 계속 다른 실행에 묶여 있다.
   */
  async reclaimExpiredCompanyTierLeases(
    leaseCutoff: string,
    now: string,
    tx: DbClient,
  ): Promise<void> {
    await tx.executeRaw`
      UPDATE company_tier_assessment_run_items
      SET result_status = 'failed', failure_code = 'lease_expired',
          completed_at = ${at(now)}, attempt_count = attempt_count + 1
      WHERE result_status = 'pending'
        AND company_tier_run_id IN (
          SELECT r.company_tier_run_id FROM company_tier_assessment_runs r
          WHERE r.status = 'pending' AND r.created_at <= ${at(leaseCutoff)}
        )
    `;
    await tx.executeRaw`
      UPDATE company_tier_assessment_runs
      SET status = CASE
            WHEN EXISTS (
              SELECT 1 FROM company_tier_assessment_run_items i
              WHERE i.company_tier_run_id = company_tier_assessment_runs.company_tier_run_id
                AND i.result_status = 'failed'
            ) THEN 'partial' ELSE 'completed' END,
          completed_at = ${at(now)}
      WHERE status = 'pending' AND created_at <= ${at(leaseCutoff)}
    `;
  }

  /**
   * 회사 tier 대기열을 고른다.
   *
   * 비교 회사를 먼저 넣고, 받은 회사를 받은 순서대로 상한까지 넣는다.
   * 사람 override 가 걸린 회사와 다른 실행이 처리 중인 회사는 제외한다.
   * 여기서 고른 차례가 곧 `selection_order` 다.
   */
  async selectCompanyTierQueue(
    collectionRunId: string,
    candidateContextVersion: string,
    contractVersion: number,
    today: string,
    limit: number,
    /** 고른 공고의 회사와 앞서 공고만 분석한 회사의 순서다. 비교 회사와 이 회사만 이 순서로 고른다. */
    companyOrder: string[],
    tx: DbClient,
  ): Promise<QueuedCompanyRow[]> {
    const chosen =
      companyOrder.length === 0
        ? Sql.sql`AND g.disposition = 'benchmark'`
        : Sql.sql`AND (g.disposition = 'benchmark' OR g.company_key IN (${Sql.join(companyOrder)}))`;
    const rows = await tx.queryRaw<RawRow[]>`
      SELECT g.company_key, g.company_name, g.active_position_count, g.first_seen_at,
             g.disposition, prior.company_tier_assessment_id AS prior_assessment_id,
             prior.recommended_tier AS prior_tier, prior.reason AS prior_reason,
             prior.valid_until AS prior_valid_until
      FROM (
        SELECT p.company_key,
               MIN(p.company_name) AS company_name,
               COUNT(*) AS active_position_count,
               MIN(p.first_seen_at) AS first_seen_at,
               'analyze' AS disposition
        FROM position_collection_items pci
        JOIN positions p ON p.position_id = pci.position_id
        WHERE pci.run_id = ${collectionRunId}
        GROUP BY p.company_key
        UNION ALL
        SELECT pref.company_key, pref.company_name, 0,
               ${`${today}T00:00:00.000Z`}, 'benchmark'
        FROM company_preferences pref WHERE pref.disposition = 'benchmark'
      ) g
      LEFT JOIN company_tier_assessments prior ON prior.company_tier_assessment_id = (
        SELECT a.company_tier_assessment_id
        FROM company_tier_assessments a
        WHERE a.company_key = g.company_key
          AND a.candidate_context_version = ${candidateContextVersion}
          AND a.contract_version = ${contractVersion}
        ORDER BY a.assessed_at DESC, a.company_tier_assessment_id DESC
        LIMIT 1
      )
      WHERE NOT EXISTS (
          SELECT 1 FROM company_preferences pref WHERE pref.company_key = g.company_key
            AND pref.tier IS NOT NULL AND pref.disposition <> 'benchmark'
        )
        AND NOT EXISTS (
          SELECT 1 FROM company_tier_assessment_run_items li
          JOIN company_tier_assessment_runs lr ON lr.company_tier_run_id = li.company_tier_run_id
          WHERE li.company_key = g.company_key AND li.result_status = 'pending'
            AND lr.collection_run_id <> ${collectionRunId}
        )
        AND NOT EXISTS (
          SELECT 1 FROM company_tier_assessments va
          WHERE va.company_key = g.company_key
            AND va.candidate_context_version = ${candidateContextVersion}
            AND va.contract_version = ${contractVersion}
            AND va.valid_until >= ${today}
        )
        ${chosen}
      ORDER BY g.company_key ASC
    `;
    const rank = (row: RawRow) =>
      row.disposition === "benchmark"
        ? -1
        : companyOrder.indexOf(String(row.company_key));
    rows.sort((left, right) => rank(left) - rank(right));
    rows.splice(Math.trunc(limit));
    return rows.map((row) => ({
      companyKey: String(row.company_key),
      companyName: String(row.company_name),
      activePositionCount: number(row.active_position_count),
      assessmentStatus: row.prior_assessment_id === null ? "new" : "stale",
      priorTier: row.prior_tier === null ? null : number(row.prior_tier),
      priorReason: row.prior_reason === null ? null : String(row.prior_reason),
      priorValidUntil:
        row.prior_valid_until === null ? null : dateOnly(row.prior_valid_until),
    }));
  }

  async insertCompanyTierRun(
    run: CompanyTierRunRow,
    completedAt: string | null,
    items: QueuedCompanyRow[],
    tx: DbClient,
  ): Promise<void> {
    await tx.executeRaw`
      INSERT INTO company_tier_assessment_runs
        (company_tier_run_id, collection_run_id, candidate_context_version, contract_version,
         status, assessed_now_count, created_at, completed_at)
      VALUES (${run.companyTierRunId}, ${run.collectionRunId}, ${run.candidateContextVersion},
              ${run.contractVersion}, ${run.status}, ${run.assessedNowCount}, ${at(run.createdAt)},
              ${completedAt === null ? null : at(completedAt)})
    `;
    for (const [index, company] of items.entries()) {
      await tx.executeRaw`
        INSERT INTO company_tier_assessment_run_items
          (company_tier_run_id, company_key, company_name, selection_order, assessment_status,
           selection_reason, prior_tier, active_position_count, result_status,
           company_tier_assessment_id, failure_code, attempt_count, completed_at)
        VALUES (${run.companyTierRunId}, ${company.companyKey}, ${company.companyName},
                ${index + 1}, ${company.assessmentStatus},
                ${company.assessmentStatus === "new" ? "discovery" : "refresh"},
                ${company.assessmentStatus === "new" ? null : company.priorTier},
                ${company.activePositionCount}, 'pending', NULL, NULL, 0, NULL)
      `;
    }
  }

  /** 회사의 유효한 모델 평가를 찾는다. 만료된 것은 담지 않는다. */
  async findValidAssessments(
    companyKeys: string[],
    candidateContextVersion: string,
    contractVersion: number,
    today: string,
    client: DbClient,
  ): Promise<Map<string, StoredCompanyTierAssessment>> {
    if (companyKeys.length === 0) return new Map();
    const rows = await client.queryRaw<RawRow[]>`
      SELECT company_tier_assessment_id, company_key, company_name, candidate_context_version,
             contract_version, created_by_company_tier_run_id, recommended_tier, confidence,
             reason, assessment, signals_json, evidence_json, assumptions_json, assessed_at, valid_until
      FROM company_tier_assessments
      WHERE company_key IN (${Sql.join(companyKeys)})
        AND candidate_context_version = ${candidateContextVersion}
        AND contract_version = ${contractVersion}
        AND valid_until >= ${today}
      ORDER BY assessed_at ASC, company_tier_assessment_id ASC
    `;
    const latest = new Map<string, StoredCompanyTierAssessment>();
    for (const row of rows)
      latest.set(String(row.company_key), this.toAssessment(row));
    return latest;
  }

  /** 만료 여부와 무관하게 회사마다 가장 최근 평가를 찾는다. */
  async findLatestAssessments(
    companyKeys: string[],
    candidateContextVersion: string,
    contractVersion: number,
    client: DbClient,
  ): Promise<Map<string, StoredCompanyTierAssessment>> {
    if (companyKeys.length === 0) return new Map();
    const rows = await client.queryRaw<RawRow[]>`
      SELECT company_tier_assessment_id, company_key, company_name, candidate_context_version,
             contract_version, created_by_company_tier_run_id, recommended_tier, confidence,
             reason, assessment, signals_json, evidence_json, assumptions_json, assessed_at, valid_until
      FROM company_tier_assessments
      WHERE company_key IN (${Sql.join(companyKeys)})
        AND candidate_context_version = ${candidateContextVersion}
        AND contract_version = ${contractVersion}
      ORDER BY assessed_at ASC, company_tier_assessment_id ASC
    `;
    const latest = new Map<string, StoredCompanyTierAssessment>();
    for (const row of rows)
      latest.set(String(row.company_key), this.toAssessment(row));
    return latest;
  }

  private toAssessment(row: RawRow): StoredCompanyTierAssessment {
    return {
      companyTierAssessmentId: String(row.company_tier_assessment_id),
      companyKey: String(row.company_key),
      companyName: String(row.company_name),
      candidateContextVersion: String(row.candidate_context_version),
      contractVersion: number(row.contract_version),
      createdByCompanyTierRunId:
        row.created_by_company_tier_run_id === null
          ? null
          : String(row.created_by_company_tier_run_id),
      recommendedTier:
        row.recommended_tier === null ? null : number(row.recommended_tier),
      confidence: row.confidence as "low" | "medium" | "high" | null,
      reason: String(row.reason),
      assessment: row.assessment === null ? null : String(row.assessment),
      signals: jsonValue<Record<string, unknown>>(row.signals_json),
      evidence: jsonValue<unknown[]>(row.evidence_json),
      assumptions: jsonValue<string[]>(row.assumptions_json),
      assessedAt: iso(row.assessed_at),
      validUntil: dateOnly(row.valid_until),
    };
  }

  /** 평가는 더하기만 한다. 과거 행을 고치거나 지우지 않는다. */
  async insertCompanyTierAssessments(
    assessments: StoredCompanyTierAssessment[],
    tx: DbClient,
  ): Promise<void> {
    for (const assessment of assessments) {
      await tx.executeRaw`
        INSERT INTO company_tier_assessments
          (company_tier_assessment_id, company_key, company_name, candidate_context_version,
           contract_version, created_by_company_tier_run_id, recommended_tier, confidence,
           reason, assessment, signals_json, evidence_json, assumptions_json, assessed_at, valid_until)
        VALUES (${assessment.companyTierAssessmentId}, ${assessment.companyKey},
                ${assessment.companyName}, ${assessment.candidateContextVersion},
                ${assessment.contractVersion}, ${assessment.createdByCompanyTierRunId},
                ${assessment.recommendedTier}, ${assessment.confidence}, ${assessment.reason}, ${assessment.assessment ?? null},
                ${JSON.stringify(assessment.signals)}, ${JSON.stringify(assessment.evidence)},
                ${JSON.stringify(assessment.assumptions)}, ${at(assessment.assessedAt)},
                ${assessment.validUntil})
      `;
    }
  }

  async updateCompanyTierRunItems(
    updates: CompanyTierRunItemUpdate[],
    tx: DbClient,
  ): Promise<void> {
    for (const update of updates) {
      await tx.executeRaw`
        UPDATE company_tier_assessment_run_items
        SET result_status = ${update.resultStatus},
            company_tier_assessment_id = ${update.companyTierAssessmentId},
            failure_code = ${update.failureCode},
            attempt_count = attempt_count + 1,
            completed_at = ${at(update.completedAt)}
        WHERE company_tier_run_id = ${update.companyTierRunId}
          AND company_key = ${update.companyKey}
      `;
    }
  }

  async closeCompanyTierRun(
    companyTierRunId: string,
    status: "partial" | "completed",
    assessedNowCount: number,
    completedAt: string,
    tx: DbClient,
  ): Promise<void> {
    await tx.executeRaw`
      UPDATE company_tier_assessment_runs
      SET status = ${status}, assessed_now_count = ${assessedNowCount},
          completed_at = ${at(completedAt)}
      WHERE company_tier_run_id = ${companyTierRunId}
    `;
  }

  async countFailedCompanyTierItems(
    companyTierRunId: string,
    client: DbClient,
  ): Promise<number> {
    const rows = await client.queryRaw<RawRow[]>`
      SELECT COUNT(*) AS failed_count FROM company_tier_assessment_run_items
      WHERE company_tier_run_id = ${companyTierRunId} AND result_status = 'failed'
    `;
    return number(rows[0]?.failed_count ?? 0);
  }

  /** 평가 ID 로 회사 tier 평가를 읽는다. 저장된 추천의 출처를 다시 붙일 때 쓴다. */
  async findAssessmentsByIds(
    ids: string[],
    client: DbClient,
  ): Promise<Map<string, StoredCompanyTierAssessment>> {
    if (ids.length === 0) return new Map();
    const rows = await client.queryRaw<RawRow[]>`
      SELECT company_tier_assessment_id, company_key, company_name, candidate_context_version,
             contract_version, created_by_company_tier_run_id, recommended_tier, confidence,
             reason, assessment, signals_json, evidence_json, assumptions_json, assessed_at, valid_until
      FROM company_tier_assessments
      WHERE company_tier_assessment_id IN (${Sql.join(ids)})
    `;
    return new Map(
      rows.map((row) => [
        String(row.company_tier_assessment_id),
        this.toAssessment(row),
      ]),
    );
  }
}
