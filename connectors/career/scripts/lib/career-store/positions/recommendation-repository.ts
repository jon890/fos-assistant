import type { PostingCandidate } from "./posting-candidate.ts";
import { Sql } from "../database.ts";
import { stableUuid } from "./hash.ts";
import type { DbClient } from "./client.ts";
import { type RawRow, iso, at, number, jsonValue } from "./rows.ts";
import type { CompanyTierSource } from "./stored.ts";

export type RecommendationRunRow = {
  recommendationRunId: string;
  analysisRunId: string;
  collectionRunId: string;
  generatedAt: string;
  analyzedNowCount: number;
  reusedCount: number;
  pendingCount: number;
  personalExcludedCount: number;
  pendingCandidates: unknown[];
};

export type RecommendationItemRow = {
  positionId: string;
  analysisId: string;
  rankNumber: number;
  decision: "recommend" | "consider" | "hold";
  companyTier: number;
  companyTierSource: CompanyTierSource;
  companyTierAssessmentId: string | null;
};

/** 저장된 추천 하나를 다시 읽은 것. 순위 항목은 `rank_number` 순이다. */
export type StoredRecommendation = RecommendationRunRow & {
  items: StoredRecommendationItem[];
  activeCount: number;
};

export type StoredRecommendationItem = {
  candidateId: string;
  company: string;
  title: string;
  postingUrl: string;
  companyTier: number;
  companyTierSource: CompanyTierSource;
  companyTierAssessmentId: string | null;
  decision: "recommend" | "consider" | "hold";
  fitScore: number;
  reason: string;
  details: unknown[];
  nextActions: string[];
};

/**
 * `GET /runs/{id}` 가 받은 ID 가 어느 실행인지.
 *
 * 추천 실행 ID 는 분석 실행 ID 에서 만들어지므로 아직 만들어지지 않은 추천도 가리킬 수 있다.
 * 그 경우를 `recommendation-missing` 으로 구분해 호출자가 만들도록 한다.
 */
export type RunLookup =
  | { kind: "analysis"; analysisRunId: string }
  | { kind: "recommendation"; recommendationRunId: string }
  | { kind: "recommendation-missing"; analysisRunId: string };

/** 저장된 추천(`position_recommendation_*`)을 읽고 쓴다. */
export class RecommendationRepository {
  /** 추천은 더하기만 한다. 같은 분석 실행에 두 번째 추천을 만들지 않는다. */
  async insertRecommendationRun(
    run: RecommendationRunRow,
    items: RecommendationItemRow[],
    tx: DbClient,
  ): Promise<void> {
    await tx.executeRaw`
      INSERT INTO position_recommendation_runs
        (recommendation_run_id, analysis_run_id, collection_run_id, generated_at,
         analyzed_now_count, reused_count, pending_count, pending_candidates_json,
         personal_excluded_count)
      VALUES (${run.recommendationRunId}, ${run.analysisRunId}, ${run.collectionRunId},
              ${at(run.generatedAt)}, ${run.analyzedNowCount}, ${run.reusedCount},
              ${run.pendingCount}, ${JSON.stringify(run.pendingCandidates)},
              ${run.personalExcludedCount})
    `;
    for (const item of items) {
      await tx.executeRaw`
        INSERT INTO position_recommendation_items
          (recommendation_run_id, position_id, analysis_id, rank_number, decision,
           company_tier, company_tier_source, company_tier_assessment_id)
        VALUES (${run.recommendationRunId}, ${item.positionId}, ${item.analysisId},
                ${item.rankNumber}, ${item.decision}, ${item.companyTier},
                ${item.companyTierSource}, ${item.companyTierAssessmentId})
      `;
    }
  }

  /** 저장된 추천을 읽는다. 분석 실행 ID 로도 추천 실행 ID 로도 찾는다. */
  async findStoredRecommendation(
    key: { analysisRunId: string } | { recommendationRunId: string },
    client: DbClient,
  ): Promise<StoredRecommendation | undefined> {
    const where =
      "analysisRunId" in key
        ? Sql.sql`analysis_run_id = ${key.analysisRunId}`
        : Sql.sql`recommendation_run_id = ${key.recommendationRunId}`;
    const runRows = await client.queryRaw<RawRow[]>`
      SELECT recommendation_run_id, analysis_run_id, collection_run_id, generated_at,
             analyzed_now_count, reused_count, pending_count, pending_candidates_json,
             personal_excluded_count
      FROM position_recommendation_runs WHERE ${where}
    `;
    const row = runRows[0];
    if (!row) return undefined;
    const recommendationRunId = String(row.recommendation_run_id);
    const collectionRunId = String(row.collection_run_id);
    const itemRows = await client.queryRaw<RawRow[]>`
      SELECT ri.rank_number, ri.decision, ri.company_tier, ri.company_tier_source,
             ri.company_tier_assessment_id, pa.fit_score, pa.reason, pa.details_json,
             pa.next_actions_json, pv.snapshot_json
      FROM position_recommendation_items ri
      JOIN position_analyses pa ON pa.analysis_id = ri.analysis_id
      JOIN position_versions pv ON pv.position_version_id = pa.position_version_id
      WHERE ri.recommendation_run_id = ${recommendationRunId}
      ORDER BY ri.rank_number
    `;
    const activeRows = await client.queryRaw<RawRow[]>`
      SELECT COUNT(*) AS active_count FROM position_collection_items
      WHERE run_id = ${collectionRunId}
    `;
    return {
      recommendationRunId,
      analysisRunId: String(row.analysis_run_id),
      collectionRunId,
      generatedAt: iso(row.generated_at),
      analyzedNowCount: number(row.analyzed_now_count),
      reusedCount: number(row.reused_count),
      pendingCount: number(row.pending_count),
      personalExcludedCount: number(row.personal_excluded_count),
      pendingCandidates: jsonValue<unknown[]>(row.pending_candidates_json),
      activeCount: number(activeRows[0]?.active_count ?? 0),
      items: itemRows.map((item) => {
        const posting = jsonValue<PostingCandidate>(item.snapshot_json);
        return {
          candidateId: posting.id,
          company: posting.company,
          title: posting.title,
          postingUrl: posting.url,
          companyTier: number(item.company_tier),
          companyTierSource: item.company_tier_source as CompanyTierSource,
          companyTierAssessmentId:
            item.company_tier_assessment_id === null
              ? null
              : String(item.company_tier_assessment_id),
          decision: item.decision as "recommend" | "consider" | "hold",
          fitScore: number(item.fit_score),
          reason: String(item.reason),
          details: jsonValue<unknown[]>(item.details_json),
          nextActions: jsonValue<string[]>(item.next_actions_json),
        };
      }),
    };
  }

  /**
   * 실행 ID 하나가 어느 실행을 가리키는지 정한다.
   *
   * 분석 실행 ID, 그 수집 실행 ID, 저장된 추천 실행 ID 순으로 찾는다.
   * 셋 다 아니면 아직 만들어지지 않은 추천 실행 ID 일 수 있으므로,
   * 추천이 없는 분석 실행의 추천 ID 를 만들어 대조한다.
   */
  async findRunById(
    id: string,
    client: DbClient,
  ): Promise<RunLookup | undefined> {
    const analysisRows = await client.queryRaw<RawRow[]>`
      SELECT analysis_run_id FROM position_analysis_runs
      WHERE analysis_run_id = ${id} OR collection_run_id = ${id}
      ORDER BY analysis_run_id = ${id} DESC
      LIMIT 1
    `;
    if (analysisRows[0]) {
      return {
        kind: "analysis",
        analysisRunId: String(analysisRows[0].analysis_run_id),
      };
    }
    const storedRows = await client.queryRaw<RawRow[]>`
      SELECT recommendation_run_id FROM position_recommendation_runs
      WHERE recommendation_run_id = ${id}
    `;
    if (storedRows[0]) {
      return {
        kind: "recommendation",
        recommendationRunId: String(storedRows[0].recommendation_run_id),
      };
    }
    const openRows = await client.queryRaw<RawRow[]>`
      SELECT r.analysis_run_id FROM position_analysis_runs r
      WHERE NOT EXISTS (
        SELECT 1 FROM position_recommendation_runs pr
        WHERE pr.analysis_run_id = r.analysis_run_id
      )
    `;
    for (const row of openRows) {
      const analysisRunId = String(row.analysis_run_id);
      if (stableUuid(`recommendation:${analysisRunId}`) === id) {
        return { kind: "recommendation-missing", analysisRunId };
      }
    }
    return undefined;
  }
}
