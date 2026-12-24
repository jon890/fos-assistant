import type {
  AdapterCollectionResult,
  Posting,
  SourceAdapter,
} from "../types.ts";
import {
  cleanDetail,
  classify,
  closeWindow,
  isIneligibleEmployment,
  isNonTargetTitle,
  isTargetRole,
  norm,
} from "../policy.ts";

const UA = "Mozilla/5.0 (fos-assistant position recommender)";
const HOST = "https://career.kakaopaysec.com";
/** 채용 사이트가 목록 화면에서 부르는 공개 목록. HTML 에는 첫 쪽만 들어 있다. */
const LISTING_URL =
  "https://api.ninehire.com/identity-access/homepage/recruitments";
const COMPANY_ID = "54c7edd0-1f8a-11ed-bd78-476d9de76402";
const PAGE_SIZE = 20;
/** 응답의 전체 수가 잘못 와도 끝없이 부르지 않게 하는 한도 */
const MAX_PAGES = 20;

async function fetchHtml(
  url: string,
): Promise<{ ok: boolean; status: number; text: string }> {
  const r = await fetch(url, {
    headers: { "User-Agent": UA, "Accept-Language": "ko-KR,ko;q=0.9" },
    signal: AbortSignal.timeout(20_000),
  });
  return { ok: r.ok, status: r.status, text: await r.text() };
}

/** 공식 목록의 공고 주소를 마지막 쪽까지 모은다. 목록의 꼴이 다르면 0건으로 보지 않고 실패로 던진다. */
export async function readKakaopaySecuritiesUrls(
  readPage: (
    page: number,
  ) => Promise<{ ok: boolean; status: number; text: string }>,
): Promise<string[]> {
  const urls = new Set<string>();
  let read = 0;
  for (let page = 1; page <= MAX_PAGES; page++) {
    const response = await readPage(page);
    if (!response.ok) throw new Error(`HTTP ${response.status}`);
    const { count, results } = JSON.parse(response.text) as {
      count?: number;
      results?: { addressKey?: string }[];
    };
    if (typeof count !== "number" || !Array.isArray(results))
      throw new Error("목록 응답의 꼴이 다르다");
    read += results.length;
    for (const { addressKey } of results) {
      if (typeof addressKey !== "string" || !addressKey)
        throw new Error("목록 응답의 꼴이 다르다");
      urls.add(`${HOST}/job_posting/${addressKey}`);
    }
    if (read >= count) return [...urls];
    if (results.length === 0)
      throw new Error(`전체 ${count}건 가운데 ${read}건만 왔다`);
  }
  throw new Error(`목록이 ${MAX_PAGES}쪽을 넘는다`);
}

function extractNextData(html: string): Record<string, unknown> | null {
  const m = html.match(/<script id="__NEXT_DATA__"[^>]*>([\s\S]*?)<\/script>/);
  if (!m) return null;
  try {
    return JSON.parse(m[1]) as Record<string, unknown>;
  } catch {
    return null;
  }
}

function pageProps(html: string): Record<string, unknown> {
  const nextData = extractNextData(html);
  const props = nextData?.props as Record<string, unknown> | undefined;
  return (props?.pageProps as Record<string, unknown> | undefined) ?? {};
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

function asTextList(values: unknown[]): string {
  return values
    .map((value) => norm(value))
    .filter(Boolean)
    .join(", ");
}

function careerText(career: unknown): string {
  if (!career || typeof career !== "object") return "";
  const c = career as Record<string, unknown>;
  const range = c.range as Record<string, unknown> | undefined;
  return range?.over ? `경력 ${range.over}년 이상` : norm(c.type);
}

function skillsFromText(text: string): string[] {
  const skills = [
    "Kubernetes",
    "AWS",
    "GCP",
    "LangChain",
    "LlamaIndex",
    "RAG",
    "Tool Calling",
    "Java",
    "Spring",
    "Kotlin",
    "Python",
    "API",
    "Agent",
    "LLM",
  ];
  const low = text.toLowerCase();
  return skills
    .filter((skill) => low.includes(skill.toLowerCase()))
    .slice(0, 12);
}

function postingFromDetail(url: string, html: string): Posting | null {
  const props = pageProps(html);
  const recruitment =
    (props.recruitment as Record<string, unknown> | undefined) ?? {};
  const title = norm(recruitment.title ?? recruitment.externalTitle);
  const status = norm(recruitment.status);
  const deadlineType = norm(recruitment.deadlineType);
  const employment = asTextList(
    (recruitment.employmentType as unknown[]) ?? [],
  );
  const jobGroup =
    (recruitment.jobGroup as Record<string, unknown> | undefined) ?? {};
  const locations = (recruitment.jobLocations as unknown[]) ?? [];
  const location = locations
    .filter(
      (item): item is Record<string, unknown> =>
        typeof item === "object" && item !== null,
    )
    .map((item) => norm(item.placeName ?? item.addressName))
    .filter(Boolean)
    .join(", ");
  const text = htmlText(html);
  const roleSignal = `${title} ${norm(jobGroup.title)} ${careerText(recruitment.career)} ${employment}`;
  const fullText = `${roleSignal} ${text}`;

  if (!title) return null;
  if (status !== "in_progress") return null;
  if (!/지원하기/.test(text)) return null;
  if (isIneligibleEmployment(title, employment)) return null;
  if (isNonTargetTitle(title)) return null;
  if (!isTargetRole(roleSignal) && !isTargetRole(fullText)) return null;

  const id = url.match(/\/job_posting\/([A-Za-z0-9]+)/)?.[1] ?? url;
  return {
    source: "kakaopay-securities",
    discoveryMode: "official-detail",
    company: norm(recruitment.companyName) || "카카오페이증권",
    title,
    employmentType: employment || undefined,
    url,
    identityHash: `kakaopay-securities:${id}`,
    linkType: "direct_posting",
    postingStatus: "open",
    activeEvidence: `Ninehire detail status=${status}, deadlineType=${deadlineType || "unknown"}, apply button visible`,
    openedAt: norm(recruitment.createdAt),
    ...closeWindow(
      deadlineType === "until_filled" ? "" : recruitment.deadlineValue,
    ),
    category: norm(jobGroup.title),
    summary: location,
    tags: classify(fullText),
    skills: skillsFromText(fullText),
    dueTime:
      deadlineType === "until_filled" ? "" : norm(recruitment.deadlineValue),
    mainTasks: cleanDetail(
      text.match(/업무내용([\s\S]*?)(자격요건|지원자격|우대사항)/)?.[1] ?? text,
      650,
    ),
    requirements: cleanDetail(
      text.match(
        /(자격요건|지원자격)([\s\S]*?)(우대사항|채용 프로세스)/,
      )?.[2] ?? "",
      650,
    ),
    preferred: cleanDetail(
      text.match(
        /우대사항([\s\S]*?)(채용 프로세스|입사 지원자 유의사항)/,
      )?.[1] ?? "",
      500,
    ),
  };
}

export const kakaopaySecuritiesAdapter: SourceAdapter = {
  id: "kakaopay-securities",
  name: "kakaopay-securities",
  async collect(): Promise<AdapterCollectionResult> {
    const errors: string[] = [];
    let urls: string[] = [];
    let failedCount = 0;
    let listingFailed = false;
    try {
      urls = await readKakaopaySecuritiesUrls((page) =>
        fetchHtml(
          `${LISTING_URL}?companyId=${COMPANY_ID}&page=${page}&countPerPage=${PAGE_SIZE}&order=created_at_desc`,
        ),
      );
    } catch (error) {
      listingFailed = true;
      failedCount++;
      errors.push(`kakaopay-securities listing: ${error}`);
    }

    const postings: Posting[] = [];
    let skippedCount = 0;
    for (const url of urls) {
      try {
        const detail = await fetchHtml(url);
        if (!detail.ok) {
          failedCount++;
          errors.push(
            `kakaopay-securities detail ${url.replace(HOST, "")}: HTTP ${detail.status}`,
          );
          continue;
        }
        const posting = postingFromDetail(url, detail.text);
        if (posting) postings.push(posting);
        else skippedCount++;
      } catch (error) {
        failedCount++;
        errors.push(`kakaopay-securities detail fetch failed: ${error}`);
      }
    }

    return {
      postings,
      diagnostics: {
        source: "kakaopay-securities",
        status: listingFailed ? "failed" : failedCount > 0 ? "partial" : "ok",
        collectedCount: postings.length,
        skippedCount,
        failedCount,
        discoveryModes: ["official-listing", "official-detail"],
        message:
          `kakaopay-securities diagnostics: detail_candidates=${urls.length}, accepted=${postings.length}, ` +
          `skipped=${skippedCount}, failed=${failedCount}`,
      },
      errors,
    };
  },
};
