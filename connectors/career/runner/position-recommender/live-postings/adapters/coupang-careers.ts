import {
  failedCareersList,
  missingCareerEvidence,
  readCareersList,
  stripCareerHtml,
} from "./careers-list.ts";
import { execFileSync } from "node:child_process";
import { XMLParser, XMLValidator } from "fast-xml-parser";
import type {
  AdapterCollectionResult,
  Posting,
  SourceAdapter,
} from "../types.ts";
import {
  cleanDetail,
  classify,
  closeWindow,
  isContractRole,
  isNonTargetTitle,
  isTargetRole,
  norm,
} from "../policy.ts";

// Cloudflare가 봇성 UA를 막으므로 일반 브라우저 UA를 쓴다.
const UA =
  "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";
const SITEMAP_URL = "https://www.coupang.jobs/sitemap.xml";
// sitemap의 서버 역할 후보를 앞에서 자르면 뒤쪽 공고가 통째로 사라진다.
// 실측에서 Coupang Pay Core 백엔드가 40 컷에 걸려 누락됐으므로 현재 후보 수보다 넉넉히 잡는다.
const MAX_POSTINGS = 120;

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

function fetchTextWithCurl(url: string): {
  ok: boolean;
  status: number;
  text: string;
} {
  try {
    const raw = execFileSync(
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
  if (isContractRole(title)) return null;
  if (isNonTargetTitle(title)) return null;
  if (!isTargetRole(fullText)) return null;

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
    category: "Engineering & Technology",
    summary,
    tags: classify(fullText),
    skills: skillsFromTitle(title),
    dueTime: "",
    mainTasks: summary,
    requirements:
      "공식 상세 페이지 확인 필요. sitemap URL title 기반으로만 서버/플랫폼 후보를 선별했다.",
    preferred:
      "결제, 커머스, 플랫폼, AI/ML/LLM, 대규모 트래픽 경험은 공고별 상세 확인 후 판단한다.",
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
  const SITEMAP_PLACEHOLDER = /상세 페이지 확인 필요|sitemap title 기반/;
  const finalRequirements =
    requirements ||
    (SITEMAP_PLACEHOLDER.test(posting.requirements ?? "")
      ? ""
      : (posting.requirements ?? ""));
  const finalPreferred =
    preferred ||
    (SITEMAP_PLACEHOLDER.test(posting.preferred ?? "")
      ? ""
      : (posting.preferred ?? ""));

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
    requirements: finalRequirements,
    preferred: finalPreferred,
  };
}

async function enrichPostings(
  postings: Posting[],
): Promise<{ postings: Posting[]; failedCount: number; errors: string[] }> {
  const enriched: Posting[] = [];
  let failedCount = 0;
  const errors: string[] = [];
  for (const posting of postings) {
    const detail = await fetchText(posting.url);
    if (!detail.ok) {
      failedCount++;
      errors.push(
        `coupang-careers detail blocked ${posting.url}: HTTP ${detail.status}`,
      );
      enriched.push(posting);
      continue;
    }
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
  return { postings: enriched, failedCount, errors };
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
        .filter((posting): posting is Posting => posting !== null);
    } catch (error) {
      return failedCareersList("coupang-careers", error, "official-sitemap");
    }
    const items = candidates.slice(0, MAX_POSTINGS);
    const enriched = await enrichPostings(items);
    const koreaPostings = enriched.postings.filter(isKoreaPosting);

    return {
      postings: koreaPostings,
      diagnostics: {
        source: "coupang-careers",
        status: enriched.failedCount > 0 ? "partial" : "ok",
        listComplete: candidates.length === items.length,
        listedIdentityHashes,
        collectedCount: koreaPostings.length,
        skippedCount: Math.max(0, sitemapUrls.length - koreaPostings.length),
        failedCount: enriched.failedCount,
        discoveryModes: ["official-sitemap", "official-detail"],
        message:
          `coupang-careers diagnostics: sitemap_urls=${sitemapUrls.length}, ` +
          `accepted=${koreaPostings.length}, detail_failed=${enriched.failedCount}`,
      },
      errors: enriched.errors,
    };
  },
};
