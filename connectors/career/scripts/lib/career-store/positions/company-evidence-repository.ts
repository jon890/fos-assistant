import { stableUuid } from "./hash.ts";
import type { DbClient } from "./client.ts";
import {
  type RawRow,
  iso,
  dateOnly,
  at,
  jsonValue,
  optionalText,
} from "./rows.ts";
import type { CompanyEvidence, StoredCompanyEvidence } from "./schema.ts";

/** 저장할 회사 근거 한 건. 회사 식별자를 함께 담아 한 요청이 여러 회사를 다룬다. */
export type CompanyEvidenceRow = CompanyEvidence & { companyKey: string };

/** 회사 근거 행을 계약 모양으로 되돌린다. */
function toCompanyEvidence(row: RawRow): StoredCompanyEvidence {
  return {
    id: String(row.company_evidence_id),
    sourceType: row.source_type as CompanyEvidence["sourceType"],
    url: String(row.url),
    title: optionalText(row.title),
    summary: String(row.summary),
    payloadJson: jsonValue<Record<string, unknown>>(row.payload_json),
    observedAt: iso(row.observed_at),
    validUntil: dateOnly(row.valid_until),
  };
}

/** 회사 조사 근거(`company_evidence`)를 읽고 쓴다. */
export class CompanyEvidenceRepository {
  /**
   * 회사 근거를 넣거나 같은 출처의 행을 갱신한다.
   *
   * 회사 조사는 이력이 아니라 현재 상태다. 같은 `(company_key, source_type, url)` 이 다시 오면
   * 행을 늘리지 않고 갱신한다. 이력은 `company_tier_assessments` 가 담는다.
   *
   * **더 오래된 관측으로는 덮지 않는다.** 이관 명령처럼 옛 파일을 보내는 호출자가 있고,
   * 조건 없이 덮으면 방금 모은 근거가 옛 값으로 돌아간다.
   * 같은 시각이면 나중에 온 것을 남긴다. `observed_at` 을 날짜 단위로 적는 수집기와
   * 재시도가 같은 시각을 다시 보내는데, 그것까지 막으면 갱신이 드러나지 않게 사라진다.
   * 요청 안의 중복을 걷는 비교와 SQL 의 비교가 같은 부등호여야 한다.
   * 다르면 같은 근거를 한 요청에 담느냐 나눠 보내느냐에 따라 남는 값이 달라진다.
   *
   * 한 요청에 같은 키가 두 번 들어오면 행은 하나다. 저장한 키를 그대로 돌려줘
   * 호출자가 이 요청이 다룬 서로 다른 출처가 몇인지 셀 수 있게 한다.
   */
  async saveCompanyEvidence(
    rows: CompanyEvidenceRow[],
    tx: DbClient,
  ): Promise<CompanyEvidenceRow[]> {
    const byKey = new Map<string, CompanyEvidenceRow>();
    for (const row of rows) {
      const key = [row.companyKey, row.sourceType, row.url].join("\u0000");
      const kept = byKey.get(key);
      if (!kept || Date.parse(row.observedAt) >= Date.parse(kept.observedAt))
        byKey.set(key, row);
    }
    const saved = [...byKey.values()];
    for (const row of saved) {
      const id = stableUuid(
        `company-evidence:${row.companyKey}:${row.sourceType}:${row.url}`,
      );
      await tx.executeRaw`
        INSERT INTO company_evidence
          (company_evidence_id, company_key, source_type, url, title, summary,
           payload_json, observed_at, valid_until)
        VALUES (${id}, ${row.companyKey}, ${row.sourceType}, ${row.url},
                ${row.title ?? null}, ${row.summary}, ${JSON.stringify(row.payloadJson)},
                ${at(row.observedAt)}, ${row.validUntil})
        ON CONFLICT(company_key, source_type, url) DO UPDATE SET
          title = CASE WHEN excluded.observed_at >= observed_at THEN excluded.title ELSE title END,
          summary = CASE WHEN excluded.observed_at >= observed_at THEN excluded.summary ELSE summary END,
          payload_json = CASE WHEN excluded.observed_at >= observed_at THEN excluded.payload_json ELSE payload_json END,
          valid_until = CASE WHEN excluded.observed_at >= observed_at THEN excluded.valid_until ELSE valid_until END,
          observed_at = CASE WHEN excluded.observed_at >= observed_at THEN excluded.observed_at ELSE observed_at END
      `;
    }
    return saved;
  }

  /**
   * `today` 기준으로 아직 유효한 근거만 준다. `valid_until` 당일까지는 유효하다.
   *
   * 만료된 행은 지우지 않는다. 다음 수집이 같은 키로 갱신한다.
   */
  async listValidCompanyEvidence(
    company: string,
    today: string,
    client: DbClient,
  ): Promise<StoredCompanyEvidence[]> {
    const rows = await client.queryRaw<RawRow[]>`
      SELECT company_evidence_id, source_type, url, title, summary, payload_json, observed_at, valid_until
      FROM company_evidence
      WHERE company_key = ${company} AND valid_until >= ${today}
      ORDER BY source_type, url
    `;
    return rows.map(toCompanyEvidence);
  }
}
