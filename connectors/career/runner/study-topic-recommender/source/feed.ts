/**
 * RSS·Atom 파싱과 캐시를 담당하는 feed 어댑터 하부 모듈.
 * 개별 네트워크 실패는 빈 후보로 반환해 다른 소스 수집을 계속한다.
 */

import { createHash } from "crypto";
import { existsSync, mkdirSync, readFileSync, writeFileSync } from "fs";
import { join } from "path";
import { XMLParser } from "fast-xml-parser";
import { READING_CANDIDATE_EXCERPT_MAX_LENGTH } from "../reading_contracts.js";
import { failureWord, HttpStatusError } from "./adapters/types.js";

export const USER_AGENT =
  "career-os-morning/1.0 (+https://github.com/jon890/career-os; daily morning recommendation discovery)";
export const DEFAULT_TIMEOUT_MS = 8_000;
export const DEFAULT_CACHE_TTL_HOURS = 6;

export interface FeedEntry {
  title: string;
  link: string;
  published: string;
  description?: string;
}

export interface CachePayload {
  fetchedAt: string;
  feedUrl: string;
  entries: FeedEntry[];
}

// ── XML parser setup ─────────────────────────────────────────────────────────

function buildParser(): XMLParser {
  return new XMLParser({
    ignoreAttributes: false,
    attributeNamePrefix: "@_",
    removeNSPrefix: true,
    isArray: (name) => ["item", "entry", "link"].includes(name),
    trimValues: true,
  });
}

// ── feed parsing ──────────────────────────────────────────────────────────────

function resolveAtomLink(links: unknown[]): string {
  let best = "";
  for (const l of links) {
    if (typeof l !== "object" || l === null) continue;
    const link = l as Record<string, string>;
    const rel = link["@_rel"] ?? "alternate";
    const href = (link["@_href"] ?? "").trim();
    if (!href) continue;
    if (rel === "alternate") return href;
    if (!best) best = href;
  }
  return best;
}

function textValue(value: unknown): string {
  if (typeof value === "string") return value.trim();
  if (typeof value === "number") return String(value);
  if (typeof value !== "object" || value === null) return "";
  return String((value as Record<string, unknown>)["#text"] ?? "").trim();
}

function normalizeDescription(value: unknown): string | undefined {
  const text = textValue(value)
    .replace(/<[^>]+>/g, " ")
    .replace(/\s+/g, " ")
    .trim();
  return text ? text.slice(0, READING_CANDIDATE_EXCERPT_MAX_LENGTH) : undefined;
}

export function parseFeed(xmlText: string): FeedEntry[] {
  const parser = buildParser();
  let parsed: Record<string, unknown>;
  try {
    parsed = parser.parse(xmlText) as Record<string, unknown>;
  } catch {
    return [];
  }

  const entries: FeedEntry[] = [];

  // RSS 2.0
  if (parsed?.rss) {
    const rss = parsed.rss as Record<string, unknown>;
    const channel = rss?.channel as Record<string, unknown> | undefined;
    if (!channel) return entries;
    const items = Array.isArray(channel.item)
      ? channel.item
      : channel.item != null
        ? [channel.item]
        : [];
    for (const item of items as Record<string, unknown>[]) {
      entries.push({
        title: String(item.title ?? "").trim(),
        link: String(item.link ?? "").trim(),
        published: String(item.pubDate ?? item["dc:date"] ?? "").trim(),
        description: normalizeDescription(item.description ?? item.content),
      });
    }
    return entries;
  }

  // Atom 1.0
  if (parsed?.feed) {
    const feed = parsed.feed as Record<string, unknown>;
    const items = Array.isArray(feed.entry)
      ? feed.entry
      : feed.entry != null
        ? [feed.entry]
        : [];
    for (const item of items as Record<string, unknown>[]) {
      const links = Array.isArray(item.link)
        ? item.link
        : item.link != null
          ? [item.link]
          : [];
      const link = resolveAtomLink(links as unknown[]);

      const group =
        typeof item.group === "object" && item.group !== null
          ? (item.group as Record<string, unknown>)
          : undefined;
      entries.push({
        title: textValue(item.title),
        link,
        published: textValue(item.published ?? item.updated),
        description: normalizeDescription(
          item.summary ?? item.content ?? group?.description,
        ),
      });
    }
    return entries;
  }

  return entries;
}

// ── cache helpers ─────────────────────────────────────────────────────────────

function cachePathFor(cacheDir: string, feedUrl: string): string {
  const digest = createHash("sha1")
    .update(feedUrl, "utf-8")
    .digest("hex")
    .slice(0, 16);
  return join(cacheDir, `${digest}.json`);
}

function loadCached(cachePath: string): CachePayload | null {
  if (!existsSync(cachePath)) return null;
  try {
    return JSON.parse(readFileSync(cachePath, "utf-8")) as CachePayload;
  } catch {
    return null;
  }
}

// ── HTTP fetch ────────────────────────────────────────────────────────────────

async function httpGet(url: string, timeoutMs: number): Promise<string> {
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), timeoutMs);
  try {
    const res = await fetch(url, {
      signal: controller.signal,
      headers: {
        "User-Agent": USER_AGENT,
        Accept:
          "application/rss+xml, application/atom+xml, application/xml;q=0.9, text/xml;q=0.8, */*;q=0.5",
      },
    });
    if (!res.ok) throw new HttpStatusError(res.status);
    return await res.text();
  } finally {
    clearTimeout(timer);
  }
}

// ── cached feed fetch ─────────────────────────────────────────────────────────

export async function fetchFeedCached(
  feedUrl: string,
  cacheDir: string,
  ttlHours: number = DEFAULT_CACHE_TTL_HOURS,
  timeoutMs: number = DEFAULT_TIMEOUT_MS,
  onFailure?: (failure: string) => void,
): Promise<FeedEntry[]> {
  mkdirSync(cacheDir, { recursive: true });
  const cachePath = cachePathFor(cacheDir, feedUrl);
  const now = new Date();

  // fresh cache hit
  const cached = loadCached(cachePath);
  if (cached) {
    try {
      // Normalize: Python writes UTC timestamps without 'Z'; treat as UTC.
      const ts = cached.fetchedAt.match(/[Z+]/)
        ? cached.fetchedAt
        : cached.fetchedAt + "Z";
      const fetchedAt = new Date(ts);
      const ageHours = (now.getTime() - fetchedAt.getTime()) / 3_600_000;
      if (ageHours < ttlHours) return cached.entries;
    } catch {
      // corrupt fetchedAt — fall through to refresh
    }
  }

  // network fetch
  let entries: FeedEntry[];
  try {
    const body = await httpGet(feedUrl, timeoutMs);
    entries = parseFeed(body);
  } catch (error) {
    // network or parse failure → stale cache fallback. 묵은 캐시를 돌려줘도 읽지 못한 까닭은 남긴다.
    onFailure?.(failureWord("feed", error));
    if (cached) return cached.entries;
    return [];
  }

  const payload: CachePayload = {
    fetchedAt: now.toISOString(),
    feedUrl,
    entries,
  };
  try {
    writeFileSync(cachePath, JSON.stringify(payload, null, 2) + "\n", "utf-8");
  } catch {
    // cache write failure is non-fatal
  }
  return entries;
}
