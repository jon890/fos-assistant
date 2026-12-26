import { Sql } from "../database.ts";
import type { DbClient } from "./client.ts";
import { type RawRow, iso, at, number } from "./rows.ts";
import type { CompanyPreference } from "./schema.ts";

function toPreference(row: RawRow): CompanyPreference {
  return {
    companyKey: String(row.company_key),
    companyName: String(row.company_name),
    tier: row.tier === null ? null : number(row.tier),
    disposition: row.disposition as CompanyPreference["disposition"],
    ...(row.tech_blog_feed_url === null
      ? {}
      : { techBlogFeedUrl: String(row.tech_blog_feed_url) }),
    ...(row.github_org === null ? {} : { githubOrg: String(row.github_org) }),
    ...(row.dart_corp_code === null
      ? {}
      : { dartCorpCode: String(row.dart_corp_code) }),
    ...(row.blind_company_slug === null
      ? {}
      : { blindCompanySlug: String(row.blind_company_slug) }),
    updatedAt: iso(row.updated_at),
  };
}

/** 사용자가 회사마다 정한 선호(`company_preferences`)를 읽고 쓴다. */
export class PreferenceRepository {
  async listPreferences(client: DbClient): Promise<CompanyPreference[]> {
    const rows = await client.queryRaw<RawRow[]>`
      SELECT company_key, company_name, tier, disposition, tech_blog_feed_url, github_org,
             dart_corp_code, blind_company_slug,
             updated_at FROM company_preferences
    `;
    return rows.map(toPreference);
  }

  async upsertPreference(
    preference: CompanyPreference,
    tx: DbClient,
  ): Promise<void> {
    await tx.executeRaw`
      INSERT INTO company_preferences
        (company_key, company_name, tier, disposition, tech_blog_feed_url, github_org,
         dart_corp_code, blind_company_slug, updated_at)
      VALUES (${preference.companyKey}, ${preference.companyName}, ${preference.tier},
              ${preference.disposition}, ${preference.techBlogFeedUrl ?? null},
              ${preference.githubOrg ?? null}, ${preference.dartCorpCode ?? null},
              ${preference.blindCompanySlug ?? null}, ${at(preference.updatedAt)})
      ON CONFLICT(company_key) DO UPDATE SET company_name = excluded.company_name, tier = excluded.tier,
        disposition = excluded.disposition,
        tech_blog_feed_url = CASE WHEN ${Object.hasOwn(preference, "techBlogFeedUrl")} THEN excluded.tech_blog_feed_url ELSE tech_blog_feed_url END,
        github_org = CASE WHEN ${Object.hasOwn(preference, "githubOrg")} THEN excluded.github_org ELSE github_org END,
        dart_corp_code = CASE WHEN ${Object.hasOwn(preference, "dartCorpCode")} THEN excluded.dart_corp_code ELSE dart_corp_code END,
        blind_company_slug = CASE WHEN ${Object.hasOwn(preference, "blindCompanySlug")} THEN excluded.blind_company_slug ELSE blind_company_slug END,
        updated_at = excluded.updated_at
    `;
  }

  /** 이번 수집에 등장한 회사 가운데 사람 override 가 걸린 것만 고른다. */
  async findPreferencesFor(
    keys: string[],
    client: DbClient,
  ): Promise<Map<string, CompanyPreference>> {
    if (keys.length === 0) return new Map();
    const rows = await client.queryRaw<RawRow[]>`
      SELECT company_key, company_name, tier, disposition, tech_blog_feed_url, github_org,
             dart_corp_code, blind_company_slug, updated_at
      FROM company_preferences WHERE company_key IN (${Sql.join(keys)})
    `;
    return new Map(
      rows.map((row) => [String(row.company_key), toPreference(row)]),
    );
  }
}
