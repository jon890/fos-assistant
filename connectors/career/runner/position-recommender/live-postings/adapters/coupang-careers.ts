import {
  failedCareersList,
  missingCareerEvidence,
  readCareersList,
  stripCareerHtml,
} from "./careers-list.ts";
import { execFile } from "node:child_process";
import { promisify } from "node:util";
import { XMLParser, XMLValidator } from "fast-xml-parser";
import type {
  AdapterCollectionResult,
  Posting,
  SourceAdapter,
} from "../types.ts";
import { cleanDetail, classify, closeWindow, norm } from "../policy.ts";

// Cloudflare가 봇성 UA를 막으므로 일반 브라우저 UA를 쓴다.
const UA =
  "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";
const SITEMAP_URL = "https://www.coupang.jobs/sitemap.xml";
// 근무지는 상세에만 있고 제목으로 공고를 빼지 않으므로 모든 나라의 공고가 상세 조회 대상이다.
// 상한을 넘으면 사이트맵에서 최근에 바뀐 공고부터 읽는다.
export const MAX_DETAIL_FETCH = 600;
const DETAIL_CONCURRENCY = 4;
/** 상세를 이 횟수만큼 연속으로 실패하면 막힌 것으로 보고 남은 공고를 부르지 않는다. */
export const DETAIL_FAILURE_LIMIT = 5;
/** 상세 조회 전체에 쓰는 시간이다. 넘으면 남은 공고를 부르지 않아 다른 소스의 결과까지 잃지 않게 한다. */
export const DETAIL_TIME_LIMIT_MS = 120_000;

interface SitemapUrl {
  loc?: string;
  lastmod?: string;
}

interface SitemapDocument {
  urlset?: {
    url?: SitemapUrl | SitemapUrl[];
  };
}

async function fetchText(
  url: string,
): Promise<{ ok: boolean; status: number; text: string }> {
  const r = await fetch(url, {
    headers: {
      "User-Agent": UA,
      "Accept-Language": "ko-KR,ko;q=0.9,en-US;q=0.8,en;q=0.7",
    },
    signal: AbortSignal.timeout(20_000),
  });
  const text = await r.text();
  if (r.ok || r.status !== 403) {
    return { ok: r.ok, status: r.status, text };
  }

  // Cloudflare가 Coupang 채용 페이지에서 Node/undici 요청을 차단한다.
  // 같은 URL도 curl은 통과하므로 좁은 fallback으로 재시도한다.
  return fetchTextWithCurl(url);
}

async function fetchTextWithCurl(url: string): Promise<{
  ok: boolean;
  status: number;
  text: string;
}> {
  try {
    const { stdout: raw } = await promisify(execFile)(
      "curl",
      [
        "-L",
        "-sS",
        // Cloudflare가 HTTP/2 fingerprint를 challenge 페이지(403)로 막는다.
        // 같은 요청을 HTTP/1.1로 보내면 200이 온다. 이 플래그가 fallback 성공의 핵심이다.
        "--http1.1",
        "--max-time",
        "20",
        "-A",
        UA,
        "-H",
        "Accept-Language: en-US,en;q=0.9",
        "-w",
        "\n__HTTP_STATUS__:%{http_code}",
        url,
      ],
      { encoding: "utf-8", maxBuffer: 5 * 1024 * 1024 },
    );
    const marker = "\n__HTTP_STATUS__:";
    const index = raw.lastIndexOf(marker);
    if (index < 0) return { ok: false, status: 0, text: raw };
    const text = raw.slice(0, index);
    const status = Number(raw.slice(index + marker.length).trim()) || 0;
    return { ok: status >= 200 && status < 300, status, text };
  } catch (error) {
    return {
      ok: false,
      status: 0,
      text: error instanceof Error ? error.message : String(error),
    };
  }
}

function parseSitemap(xml: string): SitemapUrl[] {
  if (XMLValidator.validate(xml) !== true)
    throw new Error("사이트맵 XML을 끝까지 읽을 수 없다");
  const parsed = new XMLParser({
    ignoreAttributes: false,
    trimValues: true,
  }).parse(xml) as SitemapDocument;
  const urls = parsed.urlset?.url;
  if (!urls) return [];
  return Array.isArray(urls) ? urls : [urls];
}

function jobIdFromUrl(url: string): string {
  return (
    url.match(
      /^https:\/\/www\.coupang\.jobs\/(?:[a-z]{2}\/)?jobs\/([0-9]+)(?:[/?#]|$)/,
    )?.[1] ?? ""
  );
}

function jobIdentity(id: string): string {
  return `coupang-careers:${id}`;
}

function slugFromUrl(url: string): string {
  const match = url.match(/\/jobs\/[0-9]+\/([^/?#]+)\/?/);
  return match ? decodeURIComponent(match[1]) : "";
}

function titleFromSlug(slug: string): string {
  return slug
    .split("-")
    .filter(Boolean)
    .map((part) => {
      if (/^[A-Z0-9]+$/.test(part)) return part;
      if (/^[a-z]+$/i.test(part))
        return part.charAt(0).toUpperCase() + part.slice(1);
      return part;
    })
    .join(" ")
    .replace(/\bSr\b/g, "Sr.")
    .replace(/\bLl\b/g, "LL")
    .replace(/\bAi\b/g, "AI")
    .replace(/\bMl\b/g, "ML")
    .replace(/\bQa\b/g, "QA")
    .replace(/\bDba\b/g, "DBA")
    .replace(/\bGpu\b/g, "GPU");
}

function decodeHtml(text: string): string {
  return text
    .replace(/&amp;/g, "&")
    .replace(/&lt;/g, "<")
    .replace(/&gt;/g, ">")
    .replace(/&quot;/g, '"')
    .replace(/&#39;/g, "'")
    .replace(/&nbsp;/g, " ");
}

function stripHtml(html: string): string {
  return cleanDetail(decodeHtml(stripCareerHtml(html)), 8000);
}

function firstMatch(text: string, patterns: RegExp[]): string {
  for (const pattern of patterns) {
    const match = text.match(pattern);
    if (match?.[1]) return cleanDetail(match[1], 900);
  }
  return "";
}

function section(text: string, start: string, endMarkers: string[]): string {
  const startIndex = text.toLowerCase().indexOf(start.toLowerCase());
  if (startIndex < 0) return "";
  const rest = text.slice(startIndex + start.length);
  const endIndexes = endMarkers
    .map((marker) => rest.toLowerCase().indexOf(marker.toLowerCase()))
    .filter((index) => index >= 0);
  const endIndex =
    endIndexes.length > 0
      ? Math.min(...endIndexes)
      : Math.min(rest.length, 1600);
  return cleanDetail(rest.slice(0, endIndex), 900);
}

function skillsFromTitle(title: string): string[] {
  const known = [
    "Java",
    "Kotlin",
    "Spring",
    "Backend",
    "Back-end",
    "Platform",
    "Payment",
    "Fintech",
    "Search",
    "AI",
    "ML",
    "LLM",
    "GPU",
    "Observability",
    "Database",
  ];
  const low = title.toLowerCase();
  return known
    .filter((skill) => low.includes(skill.toLowerCase()))
    .slice(0, 12);
}

function postingFromSitemapUrl(item: SitemapUrl): Posting | null {
  const url = norm(item.loc);
  if (!/^https:\/\/www\.coupang\.jobs\/en\/jobs\/[0-9]+\//.test(url))
    return null;
  const id = jobIdFromUrl(url);
  const slug = slugFromUrl(url);
  const title = titleFromSlug(slug);
  const fullText = `Coupang ${title}`;

  if (!id || !title) return null;

  const lastmod = norm(item.lastmod);
  const summary =
    "Coupang 공식 sitemap에 노출된 개별 채용공고. 상세 fetch가 실패하면 JD 본문과 근무지는 후속 브라우저/manual 확인 필요.";

  return {
    source: "coupang-careers",
    discoveryMode: "official-sitemap",
    company: "Coupang",
    title,
    url,
    identityHash: jobIdentity(id),
    linkType: "direct_posting",
    postingStatus: "open",
    activeEvidence: `Coupang Careers official sitemap includes this direct job URL${lastmod ? `, lastmod=${lastmod}` : ""}`,
    openedAt: lastmod,
    ...closeWindow(""),
    // 읽는 응답에 직무 분류가 없어 비운다. 회사마다 고정한 값은 비개발 공고에도 붙는다.
    category: "",
    summary,
    tags: classify(fullText),
    skills: skillsFromTitle(title),
    dueTime: "",
    mainTasks: summary,
    requirements: "공식 상세 페이지 확인 필요. 제목은 sitemap 주소에서 읽었다.",
    preferred: "",
  };
}

function enrichWithDetail(posting: Posting, html: string): Posting {
  const text = stripHtml(html);
  const h1 = firstMatch(html, [/<h1[^>]*>([\s\S]*?)<\/h1>/i]);
  const title = h1 || posting.title;
  const fullText = `${title} ${text}`;
  const location = firstMatch(text, [
    /Location\s+(.+?)\s+Updated/i,
    /Location\s+(.+?)\s+Apply now/i,
  ]);
  const updated = firstMatch(text, [/Updated\s+([0-9/.-]+)/i]);
  const description = section(text, "Description", [
    "Key Responsibilities",
    "Basic Qualifications",
    "Preferred Qualifications",
    "Qualifications",
    "Recruitment Process",
    "Location",
  ]);
  const responsibilities = section(text, "Key Responsibilities", [
    "Basic Qualifications",
    "Preferred Qualifications",
    "Qualifications",
    "Recruitment Process",
    "Location",
  ]);

  // Try multiple heading variants: Coupang postings use English headings but may vary
  const requirements =
    section(text, "Basic Qualifications", [
      "Preferred Qualifications",
      "Preferred Experiences",
      "Recruitment Process",
      "Why Coupang",
      "Location",
    ]) ||
    section(text, "Qualifications", [
      "Preferred Qualifications",
      "Preferred Experiences",
      "Recruitment Process",
      "Why Coupang",
      "Location",
    ]) ||
    section(text, "Requirements", [
      "Preferred Qualifications",
      "Preferred Experiences",
      "Recruitment Process",
      "Why Coupang",
      "Location",
    ]) ||
    section(text, "자격 요건", [
      "우대 사항",
      "우대사항",
      "전형 절차",
      "Preferred",
      "Recruitment Process",
    ]) ||
    section(text, "자격요건", [
      "우대 사항",
      "우대사항",
      "전형 절차",
      "Preferred",
      "Recruitment Process",
    ]);

  const preferred =
    section(text, "Preferred Qualifications", [
      "Recruitment Process",
      "Why Coupang",
      "Location",
    ]) ||
    section(text, "Preferred Experiences", [
      "Recruitment Process",
      "Why Coupang",
      "Location",
    ]) ||
    section(text, "우대 사항", [
      "전형 절차",
      "Recruitment Process",
      "Location",
    ]) ||
    section(text, "우대사항", ["전형 절차", "Recruitment Process", "Location"]);

  const skills = [
    ...new Set([...posting.skills, ...skillsFromTitle(fullText)]),
  ].slice(0, 12);

  // enrichWithDetail is only called on HTTP 200 detail fetches.
  // When detail is available, clear the sitemap-only placeholder from postingFromSitemapUrl.

  return {
    ...posting,
    title,
    activeEvidence: `${posting.activeEvidence}; detail fetch HTTP 200${updated ? `, updated=${updated}` : ""}`,
    openedAt: updated || posting.openedAt,
    summary: location
      ? `Location: ${location}. ${description || posting.summary}`
      : description || posting.summary,
    tags: classify(fullText),
    skills,
    dueTime: updated || posting.dueTime,
    mainTasks:
      [description, responsibilities].filter(Boolean).join(" ") ||
      posting.mainTasks,
    requirements,
    preferred,
  };
}

async function enrichPostings(postings: Posting[]): Promise<{
  postings: Posting[];
  failedCount: number;
  uncheckedCount: number;
  errors: string[];
}> {
  const enriched: Posting[] = [];
  let failedCount = 0;
  const errors: string[] = [];
  let consecutiveFailures = 0;
  let checkedCount = 0;
  const deadline = Date.now() + DETAIL_TIME_LIMIT_MS;
  while (
    checkedCount < postings.length &&
    consecutiveFailures < DETAIL_FAILURE_LIMIT &&
    Date.now() < deadline
  ) {
    const batch = postings.slice(
      checkedCount,
      checkedCount + DETAIL_CONCURRENCY,
    );
    checkedCount += batch.length;
    const details = await Promise.all(
      batch.map(({ url }) =>
        fetchText(url).catch((error) => ({
          ok: false,
          status: 0,
          text: String(error),
        })),
      ),
    );
    for (const [index, posting] of batch.entries()) {
      const detail = details[index]!;
      if (!detail.ok) {
        failedCount++;
        consecutiveFailures++;
        errors.push(
          `coupang-careers detail blocked ${posting.url}: HTTP ${detail.status}`,
        );
        enriched.push(posting);
        continue;
      }
      consecutiveFailures = 0;
      const parsed = enrichWithDetail(posting, detail.text);
      if (!isKoreaPosting(parsed)) {
        const reason = missingCareerEvidence(
          stripHtml(detail.text),
          parsed.title,
        );
        if (reason) {
          failedCount++;
          errors.push(
            `coupang-careers detail ${posting.identityHash}: ${reason}`,
          );
        }
      }
      enriched.push(parsed);
    }
  }
  const uncheckedCount = postings.length - checkedCount;
  if (uncheckedCount > 0)
    errors.push(
      `coupang-careers detail: 연속 실패나 시간 상한 때문에 확인하지 않은 공고 ${uncheckedCount}건`,
    );
  return { postings: enriched, failedCount, uncheckedCount, errors };
}

function isKoreaPosting(posting: Posting): boolean {
  const location = posting.summary.match(/^Location:\s*([^.]*)\./)?.[1] ?? "";
  if (location) return /Seoul|South Korea|서울/.test(location);
  return /Seoul|South Korea|서울/.test(posting.title);
}

export const coupangCareersAdapter: SourceAdapter = {
  id: "coupang-careers",
  name: "coupang-careers",
  async collect(): Promise<AdapterCollectionResult> {
    let sitemapUrls: SitemapUrl[];
    let listedIdentityHashes: string[];
    let candidates: Posting[];
    try {
      const sitemap = await fetchText(SITEMAP_URL);
      if (!sitemap.ok) throw new Error(`HTTP ${sitemap.status}`);
      sitemapUrls = readCareersList(parseSitemap(sitemap.text)).rows;
      if (
        sitemapUrls.some(
          (item) => typeof item?.loc !== "string" || !item.loc.trim(),
        )
      )
        throw new Error("사이트맵에 주소가 빠진 항목이 있다");
      const jobIds = sitemapUrls
        .map((item) => jobIdFromUrl(norm(item.loc)))
        .filter(Boolean);
      if (jobIds.length === 0) throw new Error("사이트맵에 공고 주소가 없다");
      listedIdentityHashes = [...new Set(jobIds)].map(jobIdentity);
      candidates = sitemapUrls
        .map(postingFromSitemapUrl)
        .filter((posting): posting is Posting => posting !== null)
        .sort((a, b) => b.openedAt.localeCompare(a.openedAt));
    } catch (error) {
      return failedCareersList("coupang-careers", error, "official-sitemap");
    }
    const items = candidates.slice(0, MAX_DETAIL_FETCH);
    const enriched = await enrichPostings(items);
    const koreaPostings = enriched.postings.filter(isKoreaPosting);

    return {
      postings: koreaPostings,
      diagnostics: {
        source: "coupang-careers",
        status: enriched.failedCount > 0 ? "partial" : "ok",
        listComplete:
          candidates.length === items.length && enriched.uncheckedCount === 0,
        listedIdentityHashes,
        collectedCount: koreaPostings.length,
        skippedCount: Math.max(0, sitemapUrls.length - koreaPostings.length),
        failedCount: enriched.failedCount,
        discoveryModes: ["official-sitemap", "official-detail"],
        message:
          `coupang-careers diagnostics: sitemap_urls=${sitemapUrls.length}, ` +
          `accepted=${koreaPostings.length}, detail_failed=${enriched.failedCount}, detail_unchecked=${candidates.length - items.length + enriched.uncheckedCount}`,
      },
      errors: enriched.errors,
    };
  },
};
