import type {
  PostingCandidate,
  SourceDiagnostic,
} from "./posting-candidate.ts";
import { Sql } from "../database.ts";
import { companyKey, positionContentHash, positionIdentity } from "./hash.ts";
import type { DbClient } from "./client.ts";
import { type RawRow, iso, at, number, jsonValue } from "./rows.ts";
import type { CompanyActivePosting } from "./schema.ts";

export type CollectionRunRow = {
  collectionRunId: string;
  collectedAt: string;
  personalExcludedCount: number;
};

export type CollectionPositionRow = {
  positionId: string;
  positionVersionId: string;
  companyKey: string;
  companyName: string;
  postingUrl: string;
  contentHash: string;
};

/** 추천 응답이 공고마다 담는 원본. 공고 본문은 이번 수집이 담은 version 의 것이다. */
export type RecommendationPositionRow = {
  positionId: string;
  positionVersionId: string;
  companyKey: string;
  contentHash: string;
  posting: PostingCandidate;
};

/** 공고 하나가 이번 수집에서 차지한 자리. `saveCollection` 이 만들어 응답 조립에 넘긴다. */
export type UpsertedPosition = {
  positionId: string;
  positionVersionId: string;
  contentHash: string;
  posting: PostingCandidate;
};

/**
 * 수집한 공고를 읽고 쓴다.
 *
 * 수집 실행과 진단(`position_collection_*`, `position_source*`), 공고와 그 version(`positions`, `position_versions`)은
 * 수집 하나를 저장할 때 함께 바뀌므로 한곳에 둔다.
 */
export class CollectionRepository {
  async listActiveCompanyPostings(
    company: string,
    client: DbClient,
  ): Promise<CompanyActivePosting[]> {
    const rows = await client.queryRaw<RawRow[]>`
      SELECT title, normalized_url, first_seen_at FROM positions
      WHERE company_key = ${company} AND lifecycle = 'active'
      ORDER BY first_seen_at DESC, position_id
    `;
    return rows.map((row) => ({
      title: String(row.title),
      url: String(row.normalized_url),
      firstSeenAt: iso(row.first_seen_at),
    }));
  }

  /**
   * 수집 실행 행을 잠근다.
   *
   * 멱등 키가 다른 두 요청이 같은 수집 실행에 동시에 와도 뒤의 것이 앞의 것을 기다리게 한다.
   *
   * 행이 없을 때만 자리를 만든다. 쓰기 transaction 이 파일을 잠그고 있어 다른 실행과 겹치지 않는다.
   */
  async lockCollectionRun(
    collectionRunId: string,
    collectedAt: string,
    tx: DbClient,
  ): Promise<void> {
    const locked = await tx.queryRaw<RawRow[]>`
      SELECT run_id FROM position_collection_runs WHERE run_id = ${collectionRunId}
    `;
    if (locked.length > 0) return;
    await tx.executeRaw`
      INSERT INTO position_collection_runs
        (run_id, idempotency_key, collected_at, status, active_count, personal_excluded_count)
      VALUES (${collectionRunId}, ${`collection:${collectionRunId}`}, ${at(collectedAt)},
              'processing', 0, 0)
      ON CONFLICT(run_id) DO NOTHING
    `;
    await tx.queryRaw`
      SELECT run_id FROM position_collection_runs WHERE run_id = ${collectionRunId}
    `;
  }

  async findCollectionRun(
    collectionRunId: string,
    client: DbClient,
  ): Promise<CollectionRunRow | undefined> {
    const rows = await client.queryRaw<RawRow[]>`
      SELECT run_id, collected_at, personal_excluded_count
      FROM position_collection_runs WHERE run_id = ${collectionRunId}
    `;
    const row = rows[0];
    if (!row) return undefined;
    return {
      collectionRunId: String(row.run_id),
      collectedAt: iso(row.collected_at),
      personalExcludedCount: number(row.personal_excluded_count),
    };
  }

  async completeCollectionRun(
    collectionRunId: string,
    collectedAt: string,
    activeCount: number,
    personalExcludedCount: number,
    tx: DbClient,
  ): Promise<void> {
    await tx.executeRaw`
      UPDATE position_collection_runs
      SET collected_at = ${at(collectedAt)}, status = 'completed', active_count = ${activeCount},
          personal_excluded_count = ${personalExcludedCount}
      WHERE run_id = ${collectionRunId}
    `;
  }

  async ensureSources(sources: string[], tx: DbClient): Promise<void> {
    for (const source of new Set(sources)) {
      await tx.executeRaw`
        INSERT INTO position_sources (source_key, enabled) VALUES (${source}, 1)
        ON CONFLICT(source_key) DO UPDATE SET enabled = excluded.enabled
      `;
    }
  }

  /**
   * 바뀐 공고만 쓴다.
   *
   * 본문이 그대로면 `position_versions` 에 새 행을 만들지 않고 기존 version 을 다시 쓴다.
   */
  async upsertPositions(
    candidates: PostingCandidate[],
    collectedAt: string,
    tx: DbClient,
  ): Promise<UpsertedPosition[]> {
    const upserted: UpsertedPosition[] = [];
    for (const posting of candidates) {
      const identityHash = positionIdentity(posting).slice(
        posting.source.length + 1,
      );
      const contentHash = positionContentHash(posting);
      await tx.executeRaw`
        INSERT INTO positions
          (position_id, source_key, identity_hash, normalized_url, company_key, company_name,
           title, lifecycle, first_seen_at, last_seen_at)
        VALUES (${crypto.randomUUID()}, ${posting.source}, ${identityHash}, ${posting.url},
                ${companyKey(posting.company)}, ${posting.company}, ${posting.title}, 'active',
                ${at(collectedAt)}, ${at(collectedAt)})
        ON CONFLICT(source_key, identity_hash) DO UPDATE SET normalized_url = excluded.normalized_url,
          company_key = excluded.company_key, company_name = excluded.company_name,
          title = excluded.title, lifecycle = 'active', last_seen_at = excluded.last_seen_at
      `;
      const positionRows = await tx.queryRaw<RawRow[]>`
        SELECT position_id FROM positions
        WHERE source_key = ${posting.source} AND identity_hash = ${identityHash}
      `;
      const positionId = String(positionRows[0]!.position_id);
      const positionVersionId = await this.insertPositionVersionIfNew(
        positionId,
        contentHash,
        posting,
        collectedAt,
        tx,
      );
      upserted.push({ positionId, positionVersionId, contentHash, posting });
    }
    return upserted;
  }

  private async insertPositionVersionIfNew(
    positionId: string,
    contentHash: string,
    snapshot: PostingCandidate,
    observedAt: string,
    tx: DbClient,
  ): Promise<string> {
    await tx.executeRaw`
      INSERT OR IGNORE INTO position_versions
        (position_version_id, position_id, content_hash, snapshot_json, observed_at)
      VALUES (${crypto.randomUUID()}, ${positionId}, ${contentHash}, ${JSON.stringify(snapshot)},
              ${at(observedAt)})
    `;
    const rows = await tx.queryRaw<RawRow[]>`
      SELECT position_version_id FROM position_versions
      WHERE position_id = ${positionId} AND content_hash = ${contentHash}
    `;
    return String(rows[0]!.position_version_id);
  }

  /**
   * 이번 수집에서 보이지 않은 공고를 `not_seen` 으로 내린다.
   * 수집이 성공하고 목록을 끝까지 읽은 소스만 대상이다.
   */
  async markMissingPositionsNotSeen(
    okSources: string[],
    seenPositionIds: string[],
    tx: DbClient,
  ): Promise<void> {
    if (okSources.length === 0) return;
    const seen =
      seenPositionIds.length === 0
        ? Sql.empty
        : Sql.sql`AND position_id NOT IN (${Sql.join(seenPositionIds)})`;
    await tx.executeRaw`
      UPDATE positions SET lifecycle = 'not_seen'
      WHERE lifecycle = 'active' AND source_key IN (${Sql.join(okSources)}) ${seen}
    `;
  }

  /**
   * 상세로 끝난 것을 확인한 공고만 내린다.
   * 목록을 끝까지 읽지 않은 날에도 이 공고는 내린다. 목록에 없는 공고는 건드리지 않는다.
   */
  async markIdentitiesNotSeen(
    sourceKey: string,
    identityHashes: string[],
    tx: DbClient,
  ): Promise<void> {
    if (identityHashes.length === 0) return;
    await tx.executeRaw`
      UPDATE positions SET lifecycle = 'not_seen'
      WHERE source_key = ${sourceKey} AND lifecycle = 'active'
        AND identity_hash IN (${Sql.join(identityHashes)})
    `;
  }

  /** 상세가 active 로 확인된 공고의 확인 시각만 고친다. 제목과 본문은 그대로 둔다. */
  async touchWantedLastSeen(
    identityHashes: string[],
    seenAt: string,
    tx: DbClient,
  ): Promise<void> {
    if (identityHashes.length === 0) return;
    const storedAt = at(seenAt);
    await tx.executeRaw`
      UPDATE positions SET last_seen_at = ${storedAt}
      WHERE source_key = 'wanted' AND lifecycle = 'active'
        AND identity_hash IN (${Sql.join(identityHashes)})
    `;
  }

  /**
   * 상세를 물어본 시각만 남긴다. 상태와 확인 시각은 그대로 둔다.
   * 결과가 무엇이든 다음 차례는 이 시각이 늦은 공고가 뒤로 간다.
   */
  async markWantedDetailAsked(
    identityHashes: string[],
    askedAt: string,
    tx: DbClient,
  ): Promise<void> {
    if (identityHashes.length === 0) return;
    const storedAt = at(askedAt);
    await tx.executeRaw`
      UPDATE positions SET detail_asked_at = ${storedAt}
      WHERE source_key = 'wanted'
        AND identity_hash IN (${Sql.join(identityHashes)})
    `;
  }

  /**
   * 이번 목록에 없고, 아직 활성인 원티드 공고를 물어본 지 오래된 순으로 고른다.
   * 한 번도 묻지 않은 공고가 앞이다. 식별자가 `wanted:` 와 숫자인 것만 고른다.
   */
  async listWantedRecheckIdentities(
    excludedIdentityHashes: string[],
    limit: number,
    tx: DbClient,
  ): Promise<string[]> {
    if (limit <= 0) return [];
    const excluded =
      excludedIdentityHashes.length === 0
        ? Sql.empty
        : Sql.sql`AND identity_hash NOT IN (${Sql.join(excludedIdentityHashes)})`;
    const rows = await tx.queryRaw<RawRow[]>`
      SELECT identity_hash FROM positions
      WHERE source_key = 'wanted' AND lifecycle = 'active'
        AND identity_hash GLOB 'wanted:[0-9]*'
        ${excluded}
      ORDER BY detail_asked_at ASC, last_seen_at ASC, position_id ASC
      LIMIT ${limit}
    `;
    return rows
      .map((row) => String(row.identity_hash))
      .filter((identity) => /^wanted:\d+$/.test(identity));
  }

  /** 서울 날짜 기준으로 오늘 남은 재확인 횟수다. 날짜가 바뀌면 다시 센다. */
  async wantedRecheckRemaining(
    day: string,
    dailyLimit: number,
    tx: DbClient,
  ): Promise<number> {
    const rows = await tx.queryRaw<RawRow[]>`
      SELECT detail_recheck_day, detail_recheck_used FROM position_sources
      WHERE source_key = 'wanted'
    `;
    const row = rows[0];
    if (!row || String(row.detail_recheck_day ?? "") !== day) return dailyLimit;
    return Math.max(0, dailyLimit - number(row.detail_recheck_used));
  }

  /** 오늘 재확인으로 실제로 부른 건수를 더한다. 확인하지 않은 나머지는 세지 않는다. */
  async recordWantedRecheckUse(
    day: string,
    count: number,
    tx: DbClient,
  ): Promise<void> {
    if (count <= 0) return;
    await tx.executeRaw`
      INSERT INTO position_sources
        (source_key, enabled, detail_recheck_day, detail_recheck_used)
      VALUES ('wanted', 1, ${day}, ${count})
      ON CONFLICT(source_key) DO UPDATE SET
        detail_recheck_used = CASE
          WHEN position_sources.detail_recheck_day = ${day}
            THEN position_sources.detail_recheck_used + ${count}
          ELSE ${count}
        END,
        detail_recheck_day = ${day}
    `;
  }

  async upsertDiagnostics(
    collectionRunId: string,
    diagnostics: SourceDiagnostic[],
    tx: DbClient,
  ): Promise<void> {
    for (const diagnostic of diagnostics) {
      await tx.executeRaw`
        INSERT INTO position_source_run_diagnostics
          (run_id, source_key, status, collected_count, imported_count, skipped_count,
           failed_count, public_message)
        VALUES (${collectionRunId}, ${diagnostic.source}, ${diagnostic.status},
                ${diagnostic.collectedCount}, ${diagnostic.importedCount},
                ${diagnostic.skippedCount}, ${diagnostic.failedCount},
                ${diagnostic.status === "ok" ? "" : "일부 공고를 확인하지 못했습니다."})
        ON CONFLICT(run_id, source_key) DO UPDATE SET status = excluded.status,
          collected_count = excluded.collected_count, imported_count = excluded.imported_count,
          skipped_count = excluded.skipped_count, failed_count = excluded.failed_count,
          public_message = excluded.public_message
      `;
    }
  }

  async insertCollectionItems(
    collectionRunId: string,
    positions: UpsertedPosition[],
    tx: DbClient,
  ): Promise<void> {
    for (const entry of positions) {
      await tx.executeRaw`
        INSERT OR IGNORE INTO position_collection_items
          (run_id, position_id, position_version_id, posting_status, close_urgency)
        VALUES (${collectionRunId}, ${entry.positionId}, ${entry.positionVersionId},
                ${entry.posting.postingStatus}, ${entry.posting.closeUrgency})
      `;
    }
  }

  async listCollectionDiagnostics(
    collectionRunId: string,
    client: DbClient,
  ): Promise<Array<{ source: string; status: string; failedCount: number }>> {
    const rows = await client.queryRaw<RawRow[]>`
      SELECT source_key, status, failed_count FROM position_source_run_diagnostics
      WHERE run_id = ${collectionRunId} ORDER BY source_key
    `;
    return rows.map((row) => ({
      source: String(row.source_key),
      status: String(row.status),
      failedCount: number(row.failed_count),
    }));
  }

  /** 이번 수집이 담은 공고를 읽는다. 순서는 소스 안에서 안정된 `identity_hash` 순이다. */
  async listCollectionPositions(
    collectionRunId: string,
    client: DbClient,
  ): Promise<CollectionPositionRow[]> {
    const rows = await client.queryRaw<RawRow[]>`
      SELECT p.position_id, pv.position_version_id, p.company_key, p.company_name,
             p.normalized_url, pv.content_hash
      FROM position_collection_items pci
      JOIN positions p ON p.position_id = pci.position_id
      JOIN position_versions pv ON pv.position_version_id = pci.position_version_id
      WHERE pci.run_id = ${collectionRunId}
      ORDER BY p.source_key, p.identity_hash
    `;
    return rows.map((row) => ({
      positionId: String(row.position_id),
      positionVersionId: String(row.position_version_id),
      companyKey: String(row.company_key),
      companyName: String(row.company_name),
      postingUrl: String(row.normalized_url),
      contentHash: String(row.content_hash),
    }));
  }

  /** 이번 수집이 담은 공고를 추천 조립에 필요한 형태로 읽는다. */
  async listRecommendationPositions(
    collectionRunId: string,
    client: DbClient,
  ): Promise<RecommendationPositionRow[]> {
    const rows = await client.queryRaw<RawRow[]>`
      SELECT p.position_id, pv.position_version_id, p.company_key, pv.content_hash,
             pv.snapshot_json
      FROM position_collection_items pci
      JOIN positions p ON p.position_id = pci.position_id
      JOIN position_versions pv ON pv.position_version_id = pci.position_version_id
      WHERE pci.run_id = ${collectionRunId}
      ORDER BY p.source_key, p.identity_hash
    `;
    return rows.map((row) => ({
      positionId: String(row.position_id),
      positionVersionId: String(row.position_version_id),
      companyKey: String(row.company_key),
      contentHash: String(row.content_hash),
      posting: jsonValue<PostingCandidate>(row.snapshot_json),
    }));
  }
}
