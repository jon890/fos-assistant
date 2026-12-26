import type { CareerDatabase } from "../database.ts";
import { inWriteTransaction } from "./client.ts";
import { PolicyRepository } from "./policy-repository.ts";
import type { AnalysisPolicy } from "./schema.ts";

/** 사용자가 정하는 분석 정책을 다룬다. */
export class PolicyService {
  private readonly policies = new PolicyRepository();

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
}
