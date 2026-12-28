import { canonicalizeReadingUrl } from "../../url_identity.js";
import { failureWord, type ReadingSourceAdapter } from "./types.js";

const NAVIGATION_TITLES = new Set([
  "home",
  "about",
  "blog",
  "login",
  "sign in",
  "privacy",
  "terms",
  "더보기",
  "전체보기",
  "홈",
]);

function safeHttpsUrl(value: unknown): string | null {
  if (typeof value !== "string") return null;
  try {
    const url = new URL(value);
    return url.protocol === "https:" ? url.toString() : null;
  } catch {
    return null;
  }
}

function decodeHtml(value: string): string {
  return value
    .replace(/<[^>]+>/g, " ")
    .replace(/&nbsp;|&#160;/gi, " ")
    .replace(/&amp;/gi, "&")
    .replace(/&quot;|&#34;/gi, '"')
    .replace(/&#39;|&apos;/gi, "'")
    .replace(/&lt;/gi, "<")
    .replace(/&gt;/gi, ">")
    .replace(/\s+/g, " ")
    .trim();
}

function linkTitle(value: string): string {
  const heading = value.match(/<h[1-6]\b[^>]*>([\s\S]*?)<\/h[1-6]>/i);
  if (heading) return decodeHtml(heading[1]);
  const namedTitle = value.match(
    /<([a-z][a-z0-9]*)\b[^>]*\bclass\s*=\s*["'][^"']*title[^"']*["'][^>]*>([\s\S]*?)<\/\1>/i,
  );
  return decodeHtml(namedTitle?.[2] ?? value);
}

function comparableHost(hostname: string): string {
  return hostname.replace(/^www\./, "").toLowerCase();
}

export function extractPageLinks(
  html: string,
  sourceUrl: string,
  limit: number,
) {
  const source = new URL(sourceUrl);
  // 카드 하나가 같은 주소로 제목 링크와 단추를 함께 두므로, 주소마다 제목 링크를 고른다.
  // 머리글 안이거나 머리글을 담은 링크가 먼저고, 그 조건이 같으면 글이 긴 쪽이다.
  const found = new Map<
    string,
    { title: string; url: string; inHeading: boolean }
  >();
  const headings = [...html.matchAll(/<h([1-6])\b[^>]*>[\s\S]*?<\/h\1>/gi)].map(
    (match) => [match.index, match.index + match[0].length] as const,
  );
  const pattern =
    /<a\b[^>]*\bhref\s*=\s*["']([^"']+)["'][^>]*>([\s\S]*?)<\/a>/gi;
  for (const match of html.matchAll(pattern)) {
    const title = linkTitle(match[2] ?? "");
    if (title.length < 4 || NAVIGATION_TITLES.has(title.toLowerCase())) {
      continue;
    }
    let url: URL;
    try {
      url = new URL(match[1], source);
    } catch {
      continue;
    }
    url.hash = "";
    if (
      url.protocol !== "https:" ||
      comparableHost(url.hostname) !== comparableHost(source.hostname)
    ) {
      continue;
    }
    if (url.toString() === source.toString() || url.pathname === "/") continue;
    const inHeading =
      /<h[1-6]\b/i.test(match[2] ?? "") ||
      headings.some(([start, end]) => match.index > start && match.index < end);
    const key = canonicalizeReadingUrl(url.toString());
    const previous = found.get(key);
    if (
      previous &&
      (previous.inHeading === inHeading
        ? title.length <= previous.title.length
        : previous.inHeading)
    ) {
      continue;
    }
    found.set(key, { title, url: url.toString(), inHeading });
  }
  // 뒤에 나오는 제목 링크까지 본 다음에 자른다. 순서는 주소가 처음 나온 순서다.
  return [...found.values()].slice(0, limit).map(({ title, url }) => ({
    title,
    url,
    published: "",
    kind: "page-link" as const,
  }));
}

export const pageSourceAdapter: ReadingSourceAdapter = {
  id: "page",
  supports: (source) => Boolean(source.url),
  async collect(source, context) {
    const url = safeHttpsUrl(source.url);
    if (!url) return [];
    try {
      const response = await fetch(url, {
        headers: { "User-Agent": "career-os-morning/1.0" },
        signal: AbortSignal.timeout(context.timeoutMs),
      });
      if (response.ok) {
        const links = extractPageLinks(
          await response.text(),
          url,
          context.maxCandidatesPerSource,
        );
        return links;
      }
      context.onFailure?.(failureWord("page", response.status));
    } catch (error) {
      context.onFailure?.(failureWord("page", error));
    }
    return [];
  },
};
