import {
  failedCareersList,
  missingCareerEvidence,
  readCareersList,
} from "./careers-list.ts";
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
} from "../policy.ts";

const UA = "Mozilla/5.0 (fos-assistant position recommender)";
const HOST = "https://kurly.career.greetinghr.com";
const LISTING_URL = `${HOST}/ko/recruiting`;

async function fetchHtml(
  url: string,
): Promise<{ ok: boolean; status: number; text: string }> {
  const response = await fetch(url, {
    headers: { "User-Agent": UA, "Accept-Language": "ko-KR,ko;q=0.9" },
    signal: AbortSignal.timeout(20_000),
  });
  return {
    ok: response.ok,
    status: response.status,
    text: await response.text(),
  };
}

function absoluteUrl(pathOrUrl: string): string {
  return pathOrUrl.startsWith("http") ? pathOrUrl : `${HOST}${pathOrUrl}`;
}

export function extractKurlyDetailUrls(html: string): string[] {
  const urls = new Set<string>();
  const matcher =
    /(?:https:\/\/kurly\.career\.greetinghr\.com)?\/ko\/o\/[0-9]+/g;
  let match: RegExpExecArray | null;
  while ((match = matcher.exec(html)) !== null) urls.add(absoluteUrl(match[0]));
  return [...urls];
}

function htmlTitle(html: string): string {
  const ogTitle = html.match(
    /<meta[^>]+property=["']og:title["'][^>]+content=["']([^"']+)["']/i,
  )?.[1];
  if (ogTitle)
    return cleanDetail(ogTitle, 160).replace(/\s*[-|]\s*컬리.*$/, "");
  const title = html.match(/<title[^>]*>([\s\S]*?)<\/title>/i)?.[1];
  return title ? cleanDetail(title, 160).replace(/\s*[-|]\s*컬리.*$/, "") : "";
}

function htmlText(html: string): string {
  return cleanDetail(
    html
      .replace(/<script[\s\S]*?<\/script>/gi, " ")
      .replace(/<style[\s\S]*?<\/style>/gi, " ")
      .replace(/<[^>]+>/g, " "),
    6000,
  );
}

function skillsFromText(text: string): string[] {
  const skills = [
    "Java",
    "Kotlin",
    "Spring",
    "Spring Boot",
    "JPA",
    "MySQL",
    "Kafka",
    "Redis",
    "AWS",
    "Kubernetes",
    "Python",
    "AI",
    "Agent",
    "MCP",
    "SAP",
    "ERP",
  ];
  const lower = text.toLowerCase();
  return skills
    .filter((skill) => lower.includes(skill.toLowerCase()))
    .slice(0, 12);
}

export function parseKurlyPosting(url: string, html: string): Posting | null {
  const text = htmlText(html);
  if (
    /페이지를 찾을 수 없습니다|접근 권한이 없거나|페이지가 존재하지/i.test(text)
  )
    return null;
  if (!/지원하기|지원서 작성|지원 안내/.test(text)) return null;

  const title = htmlTitle(html);
  const fullText = `${title} ${text}`;
  if (!title || isContractRole(title)) return null;
  if (isNonTargetTitle(title) || !isTargetRole(fullText)) return null;

  const id = url.match(/\/o\/([0-9]+)/)?.[1] ?? url;
  return {
    source: "kurly-careers",
    discoveryMode: "official-detail",
    company: "컬리",
    title,
    url,
    identityHash: `kurly-careers:${id}`,
    linkType: "direct_posting",
    postingStatus: "open",
    activeEvidence:
      "Kurly official GreetingHR detail page is public and shows apply guidance",
    openedAt: "",
    ...closeWindow(""),
    category: "기술",
    summary: "컬리 공식 GreetingHR 공고",
    tags: classify(fullText),
    skills: skillsFromText(fullText),
    dueTime: "",
    mainTasks: cleanDetail(
      text.match(
        /(?:주요\s*업무|담당\s*업무|업무\s*내용)([\s\S]*?)(?:자격\s*요건|자격요건|지원\s*자격|지원자격|우대\s*사항|우대사항)/,
      )?.[1] ?? text,
      650,
    ),
    requirements: cleanDetail(
      text.match(
        /(?:자격\s*요건|자격요건|지원\s*자격|지원자격)([\s\S]*?)(?:우대\s*사항|우대사항|합류\s*여정|전형\s*절차|기타\s*사항)/,
      )?.[1] ?? "",
      650,
    ),
    preferred: cleanDetail(
      text.match(
        /(?:우대\s*사항|우대사항)([\s\S]*?)(?:합류\s*여정|전형\s*절차|기타\s*사항|지원\s*안내)/,
      )?.[1] ?? "",
      500,
    ),
  };
}

export const kurlyCareersAdapter: SourceAdapter = {
  id: "kurly-careers",
  name: "kurly-careers",
  async collect(): Promise<AdapterCollectionResult> {
    const errors: string[] = [];
    let urls: string[];
    try {
      const listing = await fetchHtml(LISTING_URL);
      if (!listing.ok) throw new Error(`HTTP ${listing.status}`);
      urls = readCareersList(extractKurlyDetailUrls(listing.text)).rows;
    } catch (error) {
      return failedCareersList("kurly-careers", error);
    }

    const postings: Posting[] = [];
    let skippedCount = 0;
    let failedCount = 0;
    for (const url of urls) {
      try {
        const detail = await fetchHtml(url);
        if (!detail.ok) {
          failedCount++;
          errors.push(
            `kurly-careers detail ${url.match(/\/o\/[0-9]+/)?.[0] ?? url}: HTTP ${detail.status}`,
          );
          continue;
        }
        const posting = parseKurlyPosting(url, detail.text);
        if (posting) postings.push(posting);
        else {
          const reason = missingCareerEvidence(
            htmlText(detail.text),
            htmlTitle(detail.text),
          );
          if (reason)
            throw new Error(
              `공고 ${url.match(/\/o\/[0-9]+/)?.[0] ?? url}: ${reason}`,
            );
          skippedCount++;
        }
      } catch (error) {
        failedCount++;
        errors.push(`kurly-careers detail fetch failed: ${error}`);
      }
    }

    return {
      postings,
      diagnostics: {
        source: "kurly-careers",
        status: failedCount > 0 ? "partial" : "ok",
        listComplete: true,
        collectedCount: postings.length,
        skippedCount,
        failedCount,
        discoveryModes: ["official-listing", "official-detail"],
        message: `kurly-careers diagnostics: detail_candidates=${urls.length}, accepted=${postings.length}, skipped=${skippedCount}, failed=${failedCount}`,
      },
      errors,
    };
  },
};
