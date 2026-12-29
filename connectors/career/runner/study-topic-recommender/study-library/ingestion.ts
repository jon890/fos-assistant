import { createHash } from "node:crypto";
import { XMLParser, XMLValidator } from "fast-xml-parser";
import type { ReadingSource } from "../reading_contracts.js";
import { parseFeed } from "../source/feed.js";
import { extractPageLinks } from "../source/adapters/page.js";
import {
  DEFAULT_RETRY_DELAYS_MS,
  RETRYABLE_HTTP_STATUSES,
  type CollectedReading,
} from "../source/adapters/types.js";
import {
  collectArchiveSource,
  type ArchiveCursor,
} from "../source/archive/index.js";
import { canonicalizeReadingUrl, readingContentKey } from "../url_identity.js";
import { CareerStoreError } from "../../lib/career-store/errors.ts";
import {
  INGESTION_PUBLISHED_MAX_LENGTH,
  INGESTION_TITLE_MAX_LENGTH,
  ingestionItemSchema,
} from "../../lib/career-store/study/schema.ts";
import type { StudyLibraryClient } from "./client.js";

export const INGESTION_BATCH_LIMIT = 100;
export const CURSOR_MAX_BYTES = 64 * 1024;

export type LibraryCollectMode = "recent" | "archive";
export type LibraryFetch = (
  input: string | URL | Request,
  init?: RequestInit,
) => Promise<Response>;

export interface StudyLibraryIngestionItem {
  contentKey: string;
  canonicalUrl: string;
  url: string;
  title: string;
  published: string;
  publishedAt: string | null;
  excerpt: string | null;
  kind: CollectedReading["kind"];
  tags: string[];
  collectedAt: string;
}

export interface StudyLibraryIngestionPayload {
  sourceKey: string;
  mode: LibraryCollectMode;
  items: StudyLibraryIngestionItem[];
  cursor: Record<string, unknown> | null;
  expectedCursorVersion: number;
  idempotencyKey: string;
}

export interface LibraryCollectStatus {
  sourceKey: string;
  status: "ingested" | "skipped" | "unavailable" | "failed";
  acceptedCount: number;
  cursorUpdated: boolean;
  reason?: string;
}

export interface CollectAndIngestResult {
  mode: LibraryCollectMode;
  sourceCount: number;
  acceptedCount: number;
  cursorUpdates: number;
  statuses: LibraryCollectStatus[];
}

interface RecentCursor {
  lastSeen?: string[];
  fetchedAt?: string;
  rssOnly?: boolean;
}

export interface CollectAndIngestOptions {
  client: StudyLibraryClient;
  sources: ReadingSource[];
  mode: LibraryCollectMode;
  sourceKey?: string;
  maxItems: number;
  resetCursor?: boolean;
  timeoutMs: number;
  fetchImpl?: LibraryFetch;
  now?: () => Date;
  youtubeApiKey?: string;
  /** 404, 500, 503 으로 실패한 소스를 다시 읽기 전에 기다리는 시간. 원소 수가 횟수다. */
  retryDelaysMs?: readonly number[];
}

function stableJson(value: unknown): string {
  if (value === null || typeof value !== "object") return JSON.stringify(value);
  if (Array.isArray(value)) return `[${value.map(stableJson).join(",")}]`;
  const record = value as Record<string, unknown>;
  return `{${Object.keys(record)
    .sort()
    .map((key) => {
      return `${JSON.stringify(key)}:${stableJson(record[key])}`;
    })
    .join(",")}}`;
}

function hash(value: unknown): string {
  return createHash("sha256").update(stableJson(value)).digest("hex");
}

function assertCursorSize(cursor: Record<string, unknown> | null): void {
  if (
    cursor &&
    Buffer.byteLength(JSON.stringify(cursor), "utf8") > CURSOR_MAX_BYTES
  ) {
    throw new Error("cursor JSON이 64KiB를 초과한다.");
  }
}

function trimLastSeen(cursor: RecentCursor): RecentCursor {
  let lastSeen = cursor.lastSeen ?? [];
  let next: RecentCursor = { ...cursor, lastSeen };
  while (
    Buffer.byteLength(JSON.stringify(next), "utf8") > CURSOR_MAX_BYTES &&
    lastSeen.length > 0
  ) {
    lastSeen = lastSeen.slice(1);
    next = { ...next, lastSeen };
  }
  assertCursorSize(next as Record<string, unknown>);
  return next;
}

function parsePublishedAt(published: string): string | null {
  if (!published.trim()) return null;
  const date = new Date(published);
  if (Number.isNaN(date.getTime())) return null;
  // 네 자리를 넘는 연도는 부호가 붙은 꼴이 되어 저장 계약이 받지 않는다. 날짜를 모르는 항목으로 둔다.
  const iso = date.toISOString();
  return /^\d{4}-/.test(iso) ? iso : null;
}

export function toIngestionItem(
  item: CollectedReading,
  collectedAt: string,
): StudyLibraryIngestionItem {
  const canonicalUrl = canonicalizeReadingUrl(item.url);
  return {
    contentKey: readingContentKey(canonicalUrl),
    canonicalUrl,
    url: item.url,
    title: item.title.trim().slice(0, INGESTION_TITLE_MAX_LENGTH),
    published: item.published.slice(0, INGESTION_PUBLISHED_MAX_LENGTH),
    publishedAt: parsePublishedAt(item.published),
    excerpt: item.excerpt ?? null,
    kind: item.kind,
    tags: [],
    collectedAt,
  };
}

/** 저장 계약에 맞지 않아 배치에서 뺀 항목이다. 키는 contentKey, 값은 어긋난 필드 이름이다. */
type ExcludedItems = Map<string, string[]>;

/** 계약에 맞으면 참이다. 아니면 어긋난 필드 이름을 `excluded` 에 남긴다. 값은 남기지 않는다. */
function acceptsItem(
  item: StudyLibraryIngestionItem,
  excluded: ExcludedItems,
): boolean {
  const parsed = ingestionItemSchema.safeParse(item);
  if (parsed.success) return true;
  excluded.set(
    item.contentKey,
    parsed.error.issues.map((issue) => issue.path.join(".")),
  );
  return false;
}

function excludedReason(excluded: ExcludedItems): string | undefined {
  if (excluded.size === 0) return undefined;
  const fields = [...new Set([...excluded.values()].flat())].sort();
  return `계약에 맞지 않아 뺀 항목 ${excluded.size}건 (필드: ${fields.join(", ")})`;
}

function assertNoDuplicateContentKeys(
  items: StudyLibraryIngestionItem[],
): void {
  const seen = new Set<string>();
  for (const item of items) {
    if (seen.has(item.contentKey)) {
      throw new Error(
        `같은 ingestion 배치에 중복 contentKey가 있다: ${item.contentKey}`,
      );
    }
    seen.add(item.contentKey);
  }
}

export function buildIngestionPayload(input: {
  sourceKey: string;
  mode: LibraryCollectMode;
  items: StudyLibraryIngestionItem[];
  cursor: Record<string, unknown> | null;
  expectedCursorVersion: number;
}): StudyLibraryIngestionPayload {
  if (input.items.length > INGESTION_BATCH_LIMIT) {
    throw new Error("ingestion items는 한 배치에 100개 이하여야 한다.");
  }
  assertNoDuplicateContentKeys(input.items);
  assertCursorSize(input.cursor);
  const contentKeys = input.items.map((item) => item.contentKey).sort();
  const idempotencySeed = {
    sourceKey: input.sourceKey,
    mode: input.mode,
    expectedCursorVersion: input.expectedCursorVersion,
    contentKeys,
    nextCursorHash: hash(input.cursor),
  };
  return {
    ...input,
    idempotencyKey: `ing:${hash(idempotencySeed).slice(0, 48)}`,
  };
}

async function fetchSourceResponse(
  url: string,
  timeoutMs: number,
  fetchImpl?: LibraryFetch,
): Promise<Response> {
  const response = await (fetchImpl ?? fetch)(url, {
    headers: { "User-Agent": "career-os-morning/1.0" },
    signal: AbortSignal.timeout(timeoutMs),
  });
  if (!response.ok) throw new Error(`HTTP ${response.status}`);
  return response;
}

function validXml(xml: string): boolean {
  return XMLValidator.validate(xml) === true;
}

function hasFeedRoot(xml: string): boolean {
  const parsed = new XMLParser({ removeNSPrefix: true }).parse(xml) as Record<
    string,
    unknown
  >;
  return (
    typeof parsed === "object" &&
    parsed !== null &&
    (parsed.rss !== undefined || parsed.feed !== undefined)
  );
}

function looksLikeHtmlDocument(html: string): boolean {
  return /<!doctype\s+html\b|<html\b|<body\b|<a\b/i.test(html);
}

async function collectRecentSource(input: {
  source: ReadingSource;
  cursor: RecentCursor;
  maxItems: number;
  timeoutMs: number;
  fetchImpl?: LibraryFetch;
  collectedAt: string;
  excluded: ExcludedItems;
}): Promise<{
  status: "collected" | "failed";
  reason?: string;
  items: StudyLibraryIngestionItem[];
  cursor: RecentCursor;
}> {
  try {
    const collected: CollectedReading[] = [];
    if (input.source.adapter === "page") {
      if (!input.source.url) throw new Error("page source URL 없음");
      const response = await fetchSourceResponse(
        input.source.url,
        input.timeoutMs,
        input.fetchImpl,
      );
      const html = await response.text();
      if (!looksLikeHtmlDocument(html))
        throw new Error("page HTML 구조가 아니다.");
      collected.push(
        ...extractPageLinks(html, input.source.url, Number.MAX_SAFE_INTEGER),
      );
    } else {
      if (!input.source.feedUrl) throw new Error("feed URL 없음");
      const response = await fetchSourceResponse(
        input.source.feedUrl,
        input.timeoutMs,
        input.fetchImpl,
      );
      const mediaType = response.headers
        .get("content-type")
        ?.split(";", 1)[0]
        .trim()
        .toLowerCase();
      if (mediaType === "text/html" || mediaType === "application/xhtml+xml") {
        throw new Error(
          `feed 콘텐츠 유형 오류 (HTTP ${response.status}, ${response.url || input.source.feedUrl}, ${mediaType})`,
        );
      }
      const xml = await response.text();
      if (!validXml(xml)) throw new Error("feed XML 파싱 실패");
      if (!hasFeedRoot(xml))
        throw new Error("feed root가 rss 또는 feed가 아니다.");
      const entries = parseFeed(xml);
      for (const entry of entries) {
        try {
          const canonicalUrl = canonicalizeReadingUrl(entry.link);
          collected.push({
            title: entry.title,
            url: canonicalUrl,
            published: entry.published || "",
            excerpt: entry.description,
            kind:
              input.source.adapter === "youtube" ||
              input.source.category === "video"
                ? "feed-video"
                : "feed-article",
          });
        } catch {
          // 잘못된 항목 하나는 정상 feed 전체 실패로 보지 않는다.
        }
      }
    }
    const previousSeen = new Set(input.cursor.lastSeen ?? []);
    const responseKeys = collected.map((item) =>
      readingContentKey(canonicalizeReadingUrl(item.url)),
    );
    const newItems: StudyLibraryIngestionItem[] = [];
    const savedKeys = new Set<string>();
    for (
      let index = 0;
      index < collected.length && newItems.length < input.maxItems;
      index += 1
    ) {
      const key = responseKeys[index];
      if (previousSeen.has(key) || savedKeys.has(key)) continue;
      const apiItem = toIngestionItem(collected[index], input.collectedAt);
      if (!acceptsItem(apiItem, input.excluded)) continue;
      newItems.push(apiItem);
      savedKeys.add(apiItem.contentKey);
    }
    const seenInCurrentResponse = (input.cursor.lastSeen ?? []).filter((key) =>
      responseKeys.includes(key),
    );
    const nextSeen = [
      ...seenInCurrentResponse,
      ...responseKeys.filter((key) => savedKeys.has(key)),
    ];
    return {
      status: "collected",
      items: newItems,
      cursor: trimLastSeen({
        lastSeen: [...new Set(nextSeen)],
        fetchedAt:
          input.source.adapter === "youtube" ? undefined : input.collectedAt,
        rssOnly: input.source.adapter === "youtube" ? true : undefined,
      }),
    };
  } catch (error) {
    return {
      status: "failed",
      reason: error instanceof Error ? error.message : String(error),
      items: [],
      cursor: input.cursor,
    };
  }
}

async function ingestPayload(
  client: StudyLibraryClient,
  payload: StudyLibraryIngestionPayload,
): Promise<number> {
  const result = await client.createIngestion(payload);
  return result.acceptedCount;
}

async function collectOneBatch(input: {
  options: CollectAndIngestOptions;
  source: ReadingSource;
  cursor: Record<string, unknown> | null;
  cursorVersion: number;
  batchLimit: number;
  collectedAt: string;
  excluded: ExcludedItems;
}): Promise<
  LibraryCollectStatus & {
    nextCursor: Record<string, unknown> | null;
    accepted: number;
  }
> {
  if (input.options.mode === "archive") {
    const result = await collectArchiveSource({
      source: input.source,
      cursor: input.cursor as ArchiveCursor | null,
      reset: input.options.resetCursor,
      context: {
        maxItems: input.batchLimit,
        timeoutMs: input.options.timeoutMs,
        fetchImpl: input.options.fetchImpl,
        youtubeApiKey: input.options.youtubeApiKey,
      },
    });
    if (result.status !== "collected") {
      return {
        sourceKey: input.source.key,
        status: result.status,
        reason: result.reason,
        acceptedCount: 0,
        cursorUpdated: false,
        nextCursor: input.cursor,
        accepted: 0,
      };
    }
    const seenContentKeys = new Set<string>();
    const items = result.items
      .map((item) => toIngestionItem(item, input.collectedAt))
      .filter((item) => {
        if (seenContentKeys.has(item.contentKey)) return false;
        seenContentKeys.add(item.contentKey);
        return acceptsItem(item, input.excluded);
      });
    const payload = buildIngestionPayload({
      sourceKey: input.source.key,
      mode: "archive",
      items,
      cursor: result.cursor,
      expectedCursorVersion: input.cursorVersion,
    });
    const accepted = await ingestPayload(input.options.client, payload);
    return {
      sourceKey: input.source.key,
      status: "ingested",
      acceptedCount: accepted,
      cursorUpdated: true,
      nextCursor: result.cursor,
      accepted,
    };
  }

  const result = await collectRecentSource({
    source: input.source,
    cursor: (input.cursor ?? {}) as RecentCursor,
    maxItems: input.batchLimit,
    timeoutMs: input.options.timeoutMs,
    fetchImpl: input.options.fetchImpl,
    collectedAt: input.collectedAt,
    excluded: input.excluded,
  });
  if (result.status !== "collected") {
    return {
      sourceKey: input.source.key,
      status: "failed",
      reason: result.reason,
      acceptedCount: 0,
      cursorUpdated: false,
      nextCursor: input.cursor,
      accepted: 0,
    };
  }
  const payload = buildIngestionPayload({
    sourceKey: input.source.key,
    mode: "recent",
    items: result.items,
    cursor: result.cursor as Record<string, unknown>,
    expectedCursorVersion: input.cursorVersion,
  });
  const accepted = await ingestPayload(input.options.client, payload);
  return {
    sourceKey: input.source.key,
    status: "ingested",
    acceptedCount: accepted,
    cursorUpdated: true,
    nextCursor: result.cursor as Record<string, unknown>,
    accepted,
  };
}

function selectedSources(
  sources: ReadingSource[],
  sourceKey?: string,
): ReadingSource[] {
  if (!sourceKey) return sources;
  const selected = sources.filter((source) => source.key === sourceKey);
  if (selected.length === 0) {
    throw new Error(`활성 소스에서 sourceKey를 찾을 수 없다: ${sourceKey}`);
  }
  return selected;
}

function failureReason(error: unknown): string {
  const message = error instanceof Error ? error.message : String(error);
  return message.split(/\r?\n/, 1)[0].slice(0, 200);
}

export async function collectAndIngestStudyLibrary(
  input: CollectAndIngestOptions,
): Promise<CollectAndIngestResult> {
  if (!Number.isInteger(input.maxItems) || input.maxItems <= 0) {
    throw new Error("maxItems는 양의 정수여야 한다.");
  }
  const sources = selectedSources(input.sources, input.sourceKey);
  if (input.resetCursor && (input.mode !== "archive" || sources.length !== 1)) {
    throw new Error("--reset-cursor는 archive 단일 source에서만 허용된다.");
  }
  const collectedAt = (input.now ?? (() => new Date()))().toISOString();
  const excludedBySource = new Map<string, ExcludedItems>();

  const collectSource = async (
    source: ReadingSource,
    previous?: LibraryCollectStatus,
  ): Promise<{ status: LibraryCollectStatus; cursorUpdates: number }> => {
    let sourceAccepted = 0;
    let sourceUpdates = 0;
    const excluded: ExcludedItems =
      excludedBySource.get(source.key) ?? new Map();
    excludedBySource.set(source.key, excluded);
    // 다시 읽을 때는 앞 시도에서 저장한 만큼을 빼고, 저장한 커서를 처음으로 되돌리지 않는다.
    const options = previous?.cursorUpdated
      ? { ...input, resetCursor: false }
      : input;
    const status = (
      result: Omit<
        LibraryCollectStatus,
        "sourceKey" | "acceptedCount" | "cursorUpdated"
      >,
    ) => ({
      status: {
        sourceKey: source.key,
        acceptedCount: (previous?.acceptedCount ?? 0) + sourceAccepted,
        cursorUpdated: (previous?.cursorUpdated ?? false) || sourceUpdates > 0,
        ...result,
      },
      cursorUpdates: sourceUpdates,
    });
    try {
      const cursorResult = await input.client.getSourceCursor(
        source.key,
        input.mode,
      );
      let cursor =
        options.resetCursor && input.mode === "archive"
          ? null
          : cursorResult.cursor;
      let cursorVersion = cursorResult.version;
      let remaining = input.maxItems - (previous?.acceptedCount ?? 0);

      do {
        const batchLimit = Math.min(
          INGESTION_BATCH_LIMIT,
          remaining || INGESTION_BATCH_LIMIT,
        );
        const batch = await collectOneBatch({
          options,
          source,
          cursor,
          cursorVersion,
          batchLimit,
          collectedAt,
          excluded,
        });
        if (batch.status !== "ingested") {
          return status({ status: batch.status, reason: batch.reason });
        }
        sourceAccepted += batch.acceptedCount;
        sourceUpdates += 1;
        cursor = batch.nextCursor;
        cursorVersion += 1;
        remaining -= batch.accepted;
        const done =
          cursor?.done === true ||
          (input.mode === "recent" && batch.accepted < batchLimit) ||
          remaining <= 0;
        if (done) break;
      } while (remaining > 0);

      return status({ status: "ingested", reason: excludedReason(excluded) });
    } catch (error) {
      if (error instanceof CareerStoreError) throw error;
      return status({ status: "failed", reason: failureReason(error) });
    }
  };

  const results: Awaited<ReturnType<typeof collectSource>>[] = [];
  for (const source of sources) results.push(await collectSource(source));
  let cursorUpdates = results.reduce((sum, r) => sum + r.cursorUpdates, 0);
  for (const delayMs of input.retryDelaysMs ?? DEFAULT_RETRY_DELAYS_MS) {
    const failed = results.flatMap(({ status }, index) =>
      status.status === "failed" &&
      RETRYABLE_HTTP_STATUSES.some((code) => status.reason === `HTTP ${code}`)
        ? [index]
        : [],
    );
    if (failed.length === 0) break;
    await new Promise((resolve) => setTimeout(resolve, delayMs));
    for (const index of failed) {
      results[index] = await collectSource(
        sources[index]!,
        results[index]!.status,
      );
      cursorUpdates += results[index]!.cursorUpdates;
    }
  }
  const statuses = results.map(({ status }) => status);

  return {
    mode: input.mode,
    sourceCount: sources.length,
    acceptedCount: statuses.reduce((sum, s) => sum + s.acceptedCount, 0),
    cursorUpdates,
    statuses,
  };
}
