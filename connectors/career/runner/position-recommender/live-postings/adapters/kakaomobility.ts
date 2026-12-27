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
const HOST = "https://kakaomobility.career.greetinghr.com";
const LISTING_URL = `${HOST}/ko/guide`;

async function fetchHtml(
  url: string,
): Promise<{ ok: boolean; status: number; text: string }> {
  const r = await fetch(url, {
    headers: { "User-Agent": UA, "Accept-Language": "ko-KR,ko;q=0.9" },
    signal: AbortSignal.timeout(20_000),
  });
  return { ok: r.ok, status: r.status, text: await r.text() };
}

function absoluteUrl(pathOrUrl: string): string {
  return pathOrUrl.startsWith("http") ? pathOrUrl : `${HOST}${pathOrUrl}`;
}

function extractDetailUrls(html: string): string[] {
  const urls = new Set<string>();
  const re =
    /(?:https:\/\/kakaomobility\.career\.greetinghr\.com)?\/ko\/o\/[0-9]+/g;
  let match: RegExpExecArray | null;
  while ((match = re.exec(html)) !== null) urls.add(absoluteUrl(match[0]));
  return [...urls];
}

function htmlTitle(html: string): string {
  const og = html.match(
    /<meta[^>]+property=["']og:title["'][^>]+content=["']([^"']+)["']/i,
  )?.[1];
  if (og)
    return cleanDetail(og, 160).replace(/\s*[-|]\s*카카오모빌리티.*$/, "");
  const title = html.match(/<title[^>]*>([\s\S]*?)<\/title>/i)?.[1];
  return title
    ? cleanDetail(title, 160).replace(/\s*[-|]\s*카카오모빌리티.*$/, "")
    : "";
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
    "MLOps",
  ];
  const low = text.toLowerCase();
  return skills
    .filter((skill) => low.includes(skill.toLowerCase()))
    .slice(0, 12);
}

function postingFromDetail(url: string, html: string): Posting | null {
  const text = htmlText(html);
  if (
    /페이지를 찾을 수 없습니다|접근 권한이 없거나|페이지가 존재하지/i.test(text)
  )
    return null;
  if (!/지원하기|지원서 작성|지원 안내/.test(text)) return null;

  const title = htmlTitle(html);
  const fullText = `${title} ${text}`;
  if (!title) return null;
  if (isContractRole(title)) return null;
  if (isNonTargetTitle(title)) return null;
  if (!isTargetRole(fullText)) return null;

  const id = url.match(/\/o\/([0-9]+)/)?.[1] ?? url;
  const isAlwaysOpen =
    /수시채용|상시채용|채용 완료 시 조기 마감|상시 영입/.test(text);
  return {
    source: "kakaomobility",
    discoveryMode: "official-detail",
    company: "카카오모빌리티",
    title,
    url,
    identityHash: `kakaomobility:${id}`,
    linkType: "direct_posting",
    postingStatus: "open",
    activeEvidence:
      "GreetingHR detail page is public and shows apply guidance/open hiring copy",
    openedAt: "",
    ...closeWindow(isAlwaysOpen ? "" : ""),
    category: "기술",
    summary: "카카오모빌리티 공식 GreetingHR 공고",
    tags: classify(fullText),
    skills: skillsFromText(fullText),
    dueTime: "",
    mainTasks: cleanDetail(
      text.match(
        /(?:합류하게\s*되면\s*이런\s*일을\s*하게\s*됩니다|하게\s*될\s*일|담당\s*업무|업무\s*내용)([\s\S]*?)(?:필요\s*역량\/경험|선호\s*역량\/경험|이런\s*분을\s*찾습니다|이런\s*분이\s*필요해요|지원\s*자격|지원자격|자격\s*요건|자격요건|필요\s*역량|필요역량|이런\s*분이면\s*더\s*좋습니다|우대\s*사항|우대사항)/,
      )?.[1] ?? text,
      650,
    ),
    requirements: cleanDetail(
      text.match(
        /(?:필요\s*역량\/경험|이런\s*분을\s*찾습니다|이런\s*분이\s*필요해요|지원\s*자격|지원자격|자격\s*요건|자격요건|필요\s*역량|필요역량)([\s\S]*?)(?:선호\s*역량\/경험|이런\s*분이면\s*더\s*좋습니다|우대\s*사항|우대사항|우대\s*역량|지원\s*안내|합류\s*여정|전형\s*안내)/,
      )?.[1] ?? text,
      650,
    ),
    preferred: cleanDetail(
      text.match(
        /(?:선호\s*역량\/경험|이런\s*분이면\s*더\s*좋습니다|우대\s*사항|우대사항|우대\s*역량)([\s\S]*?)(?:지원\s*안내|합류\s*여정|근무\s*조건|근무조건|전형\s*안내|처우\s*안내|유의사항|전형\s*절차)/,
      )?.[1] ?? "",
      500,
    ),
  };
}

export const kakaomobilityAdapter: SourceAdapter = {
  id: "kakaomobility",
  name: "kakaomobility",
  async collect(): Promise<AdapterCollectionResult> {
    const errors: string[] = [];
    let urls: string[];
    try {
      const listing = await fetchHtml(LISTING_URL);
      if (!listing.ok) throw new Error(`HTTP ${listing.status}`);
      urls = readCareersList(extractDetailUrls(listing.text)).rows;
    } catch (error) {
      return failedCareersList("kakaomobility", error);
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
            `kakaomobility detail ${url.match(/\/o\/[0-9]+/)?.[0] ?? url}: HTTP ${detail.status}`,
          );
          continue;
        }
        const posting = postingFromDetail(url, detail.text);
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
        errors.push(`kakaomobility detail fetch failed: ${error}`);
      }
    }

    return {
      postings,
      diagnostics: {
        source: "kakaomobility",
        status: failedCount > 0 ? "partial" : "ok",
        listComplete: true,
        collectedCount: postings.length,
        skippedCount,
        failedCount,
        discoveryModes: ["official-listing", "official-detail"],
        message: `kakaomobility diagnostics: detail_candidates=${urls.length}, accepted=${postings.length}, skipped=${skippedCount}, failed=${failedCount}`,
      },
      errors,
    };
  },
};
