import { CareerStoreError as ApiError } from "../errors.ts";
import type { DbClient } from "./client.ts";
import { type RawRow, at, number } from "./rows.ts";
import {
  type AnalysisPolicy,
  DEFAULT_ANALYSIS_POLICY,
  analysisPolicySchema,
} from "./schema.ts";

/** 분석 정책 한 줄(`position_analysis_policy`)을 읽고 쓴다. */
export class PolicyRepository {
  async findPolicy(client: DbClient): Promise<AnalysisPolicy | undefined> {
    const rows = await client.queryRaw<RawRow[]>`
      SELECT daily_analysis_limit, stale_after_days, default_company_tier, daily_company_tier_limit,
             company_tier_stale_after_days
      FROM position_analysis_policy WHERE singleton_id = 1
    `;
    const row = rows[0];
    if (!row) return undefined;
    return {
      schemaVersion: 3,
      dailyAnalysisLimit: number(row.daily_analysis_limit),
      staleAfterDays: number(row.stale_after_days),
      defaultCompanyTier: number(row.default_company_tier),
      dailyCompanyTierLimit: number(row.daily_company_tier_limit),
      companyTierStaleAfterDays: number(row.company_tier_stale_after_days),
    };
  }

  /** 정책 행을 잠근다. 행이 없으면 잠글 것이 없고 `upsertPolicy` 의 unique key 가 순서를 세운다. */
  async lockPolicy(tx: DbClient): Promise<void> {
    await tx.queryRaw`SELECT singleton_id FROM position_analysis_policy WHERE singleton_id = 1 `;
  }

  /** `priority_slots` 와 `aging_slots` 는 이제 쓰지 않는다. NOT NULL 이라 새 행에만 0 을 넣고, 이미 저장된 값은 건드리지 않는다. */
  async upsertPolicy(
    policy: AnalysisPolicy,
    now: string,
    tx: DbClient,
  ): Promise<void> {
    await tx.executeRaw`
      INSERT INTO position_analysis_policy
        (singleton_id, daily_analysis_limit, priority_slots,
         aging_slots, stale_after_days, default_company_tier, daily_company_tier_limit,
         company_tier_stale_after_days, updated_at)
      VALUES (1, ${policy.dailyAnalysisLimit},
              0, 0, ${policy.staleAfterDays},
              ${policy.defaultCompanyTier}, ${policy.dailyCompanyTierLimit},
              ${policy.companyTierStaleAfterDays}, ${at(now)})
      ON CONFLICT(singleton_id) DO UPDATE SET
        daily_analysis_limit = excluded.daily_analysis_limit,
        stale_after_days = excluded.stale_after_days,
        default_company_tier = excluded.default_company_tier,
        daily_company_tier_limit = excluded.daily_company_tier_limit,
        company_tier_stale_after_days = excluded.company_tier_stale_after_days,
        updated_at = excluded.updated_at
    `;
  }

  /** 실행이 쓰는 정책이다. 정한 적이 없으면 기본값이고, 저장된 줄이 깨졌으면 409 로 던진다. */
  async requirePolicy(tx: DbClient): Promise<AnalysisPolicy> {
    const stored = await this.findPolicy(tx);
    // 줄이 없을 때만 기본값을 쓴다. 깨진 줄은 사용자가 정한 값이므로 조용히 무시하지 않는다.
    if (stored === undefined) return DEFAULT_ANALYSIS_POLICY;
    const parsed = analysisPolicySchema.safeParse(stored);
    if (!parsed.success) {
      throw new ApiError(
        409,
        "POLICY_NOT_CONFIGURED",
        "저장된 포지션 분석 정책을 읽지 못했습니다. configure-policy 로 다시 저장합니다.",
      );
    }
    return parsed.data;
  }
}
