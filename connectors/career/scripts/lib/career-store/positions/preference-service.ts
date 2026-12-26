import type { CareerDatabase } from "../database.ts";
import { CareerStoreError as ApiError } from "../errors.ts";
import { inWriteTransaction } from "./client.ts";
import { PreferenceRepository } from "./preference-repository.ts";
import { type CompanyPreference, companyPreferenceSchema } from "./schema.ts";

/** 사용자가 회사마다 정하는 선호를 다룬다. */
export class PreferenceService {
  private readonly preferences = new PreferenceRepository();

  constructor(private readonly db: CareerDatabase) {}

  async listCompanyPreferences(): Promise<CompanyPreference[]> {
    const preferences = await this.preferences.listPreferences(this.db);
    return preferences.sort((left, right) =>
      left.companyKey.localeCompare(right.companyKey),
    );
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
}
