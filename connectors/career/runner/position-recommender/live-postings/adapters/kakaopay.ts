import { missingCareerEvidence, readCareersList } from "./careers-list.ts";
import { readPagedCareers } from "./paged-careers.ts";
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
  isIneligibleEmployment,
  isNonTargetTitle,
  isTargetRole,
} from "../policy.ts";

const UA = "Mozilla/5.0 (fos-assistant position recommender)";
const HOST = "https://kakaopay.career.greetinghr.com";
const LISTING_URL = `${HOST}/ko/main`;
const KAKAO_CAREERS_HOST = "https://careers.kakao.com";
const KAKAO_CAREERS_LIST_API = `${KAKAO_CAREERS_HOST}/public/api/job-list?skillSet=&part=TECHNOLOGY&company=SUBSIDIARY&employeeType=`;
const KAKAO_CAREERS_DETAIL_API = `${KAKAO_CAREERS_HOST}/public/api/job-detail`;
const MAX_KAKAO_CAREERS_PAGES = 20;

interface KakaoCareersJob {
  realId: string;
  jobOfferTitle: string;
  introduction?: string | null;
  companyCodeId: string;
  companyName: string;
  employeeTypeName: string;
  closeFlag: boolean;
  notApplyFlag: boolean;
  statusCode: string;
  regDate?: string | null;
  endDate?: string | null;
}

async function fetchHtml(
  url: string,
): Promise<{ ok: boolean; status: number; text: string }> {
  const r = await fetch(url, {
    headers: { "User-Agent": UA, "Accept-Language": "ko-KR,ko;q=0.9" },
    signal: AbortSignal.timeout(20_000),
  });
  return { ok: r.ok, status: r.status, text: await r.text() };
}

async function fetchJson<T>(url: string): Promise<T> {
  const r = await fetch(url, {
    headers: {
      "User-Agent": UA,
      Accept: "application/json",
      "Accept-Language": "ko-KR,ko;q=0.9",
    },
    signal: AbortSignal.timeout(20_000),
  });
  if (!r.ok) throw new Error(`HTTP ${r.status}`);
  return (await r.json()) as T;
}

function absoluteUrl(pathOrUrl: string): string {
  return pathOrUrl.startsWith("http") ? pathOrUrl : `${HOST}${pathOrUrl}`;
}

function extractDetailUrls(html: string): string[] {
  const urls = new Set<string>();
  const re = /(?:https:\/\/kakaopay\.career\.greetinghr\.com)?\/ko\/o\/[0-9]+/g;
  let match: RegExpExecArray | null;
  while ((match = re.exec(html)) !== null) urls.add(absoluteUrl(match[0]));
  return [...urls];
}

function htmlTitle(html: string): string {
  const og = html.match(
    /<meta[^>]+property=["']og:title["'][^>]+content=["']([^"']+)["']/i,
  )?.[1];
  if (og) return cleanDetail(og, 160);
  const title = html.match(/<title[^>]*>([\s\S]*?)<\/title>/i)?.[1];
  return title
    ? cleanDetail(title, 160).replace(/\s*[-|]\s*카카오페이.*$/, "")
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
    "RabbitMQ",
    "AWS",
    "Kubernetes",
    "Python",
    "TypeScript",
    "LLM",
    "MLOps",
  ];
  const low = text.toLowerCase();
  return skills
    .filter((skill) => low.includes(skill.toLowerCase()))
    .slice(0, 12);
}

function externalApplyUrl(text: string): string {
  const href = text.match(
    /href=["'](https:\/\/kakaopay\.career\.greetinghr\.com\/ko\/o\/[0-9]+)["']/i,
  )?.[1];
  if (href) return href;
  return (
    text.match(
      /https:\/\/kakaopay\.career\.greetinghr\.com\/ko\/o\/[0-9]+/i,
    )?.[0] ?? ""
  );
}

function isActiveKakaoCareersJob(job: KakaoCareersJob): boolean {
  return (
    job.companyCodeId === "kpay" &&
    job.statusCode === "PROGRESS" &&
    job.closeFlag === false &&
    job.notApplyFlag === false &&
    !isContractRole(job.employeeTypeName)
  );
}

async function readKakaoPayPage(page: number) {
  const data = await fetchJson<{
    jobList?: KakaoCareersJob[];
    totalJobCount?: number;
    totalPage?: number;
  }>(`${KAKAO_CAREERS_LIST_API}&page=${page}`);
  if (
    !Array.isArray(data?.jobList) ||
    typeof data.totalJobCount !== "number" ||
    !Number.isSafeInteger(data.totalJobCount) ||
    data.totalJobCount < 0 ||
    typeof data.totalPage !== "number" ||
    !Number.isSafeInteger(data.totalPage) ||
    data.totalPage < 0
  ) {
    throw new Error("목록 응답의 꼴이 다르다");
  }
  return {
    rows: data.jobList,
    totalCount: data.totalJobCount,
    totalPages: data.totalPage,
  };
}

function postingFromKakaoCareersDetail(job: KakaoCareersJob): Posting | null {
  const introduction = job.introduction ?? "";
  const text = htmlText(introduction);
  const title = cleanDetail(job.jobOfferTitle, 160);
  const fullText = `${title} ${text}`;
  const applyUrl = externalApplyUrl(introduction);
  if (!title || !applyUrl) return null;
  if (
    isIneligibleEmployment(title, job.employeeTypeName) ||
    isNonTargetTitle(title) ||
    !isTargetRole(fullText)
  )
    return null;

  return {
    source: "kakaopay",
    discoveryMode: "official-detail",
    company: job.companyName || "카카오페이",
    title,
    employmentType: job.employeeTypeName || undefined,
    url: applyUrl,
    identityHash: `kakaopay:${job.realId}`,
    linkType: "direct_posting",
    postingStatus: "open",
    activeEvidence:
      "Kakao Careers API detail confirms PROGRESS, not closed, regular employment, and a direct apply URL",
    openedAt: job.regDate ?? "",
    ...closeWindow(job.endDate ?? ""),
    category: "기술",
    summary: "카카오 Careers 공식 API에서 확인한 카카오페이 공고",
    tags: classify(fullText),
    skills: skillsFromText(fullText),
    dueTime: job.endDate ?? "",
    mainTasks: cleanDetail(
      text.match(
        /업무내용([\s\S]*?)(지원자격|자격요건|필요 역량|우대사항)/,
      )?.[1] ?? text,
      650,
    ),
    requirements: cleanDetail(
      text.match(
        /(지원자격|자격요건|필요 역량)([\s\S]*?)(우대사항|접수 방법|전형 절차)/,
      )?.[2] ?? "",
      650,
    ),
    preferred: cleanDetail(
      text.match(/우대사항([\s\S]*?)(접수 방법|전형 절차|유의사항)/)?.[1] ?? "",
      500,
    ),
  };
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
    /상시 영입|상시채용|채용 완료 시 조기 마감|수시 채용/.test(text);
  return {
    source: "kakaopay",
    discoveryMode: "official-detail",
    company: "카카오페이",
    title,
    url,
    identityHash: `kakaopay:${id}`,
    linkType: "direct_posting",
    postingStatus: "open",
    activeEvidence:
      "GreetingHR detail page is public and shows apply guidance/open hiring copy",
    openedAt: "",
    ...closeWindow(isAlwaysOpen ? "" : ""),
    category: "기술",
    summary: "카카오페이 공식 GreetingHR 공고",
    tags: classify(fullText),
    skills: skillsFromText(fullText),
    dueTime: isAlwaysOpen ? "" : "",
    mainTasks: cleanDetail(
      text.match(
        /업무내용([\s\S]*?)(필요 역량|지원자격|자격요건|선호 역량|우대사항)/,
      )?.[1] ?? text,
      650,
    ),
    requirements: cleanDetail(
      text.match(
        /(필요 역량\/경험|지원자격|자격요건)([\s\S]*?)(선호 역량|우대사항|지원 안내)/,
      )?.[2] ?? "",
      650,
    ),
    preferred: cleanDetail(
      text.match(
        /(선호 역량\/경험|우대사항)([\s\S]*?)(지원 안내|전형 절차|유의사항)/,
      )?.[2] ?? "",
      500,
    ),
  };
}

export const kakaopayAdapter: SourceAdapter = {
  id: "kakaopay",
  name: "kakaopay",
  async collect(): Promise<AdapterCollectionResult> {
    const api = await readPagedCareers(
      MAX_KAKAO_CAREERS_PAGES,
      readKakaoPayPage,
      (job) =>
        typeof job?.realId === "string" &&
        job.realId.trim() &&
        typeof job.jobOfferTitle === "string" &&
        job.jobOfferTitle.trim()
          ? job.realId
          : undefined,
    );
    const apiJobs = api.rows.filter(isActiveKakaoCareersJob);
    const errors = api.errors.map((error) => `카카오페이 API ${error}`);
    const apiPostings: Posting[] = [];
    let skippedCount = 0;
    let failedCount = api.failedCount;
    for (const listedJob of apiJobs) {
      try {
        const detail = await fetchJson<KakaoCareersJob>(
          `${KAKAO_CAREERS_DETAIL_API}?id=${encodeURIComponent(listedJob.realId)}&isAvailable=true`,
        );
        const posted =
          detail && isActiveKakaoCareersJob(detail)
            ? postingFromKakaoCareersDetail(detail)
            : null;
        if (posted) {
          apiPostings.push(posted);
          continue;
        }
        const closed =
          detail?.closeFlag === true || detail?.notApplyFlag === true;
        const title = cleanDetail(
          detail?.jobOfferTitle ?? listedJob.jobOfferTitle,
          160,
        );
        const reason = missingCareerEvidence(
          htmlText(detail?.introduction ?? ""),
          title,
          closed || isContractRole(detail?.employeeTypeName ?? ""),
        );
        if (reason) throw new Error(reason);
        skippedCount++;
      } catch (error) {
        failedCount++;
        errors.push(
          `kakao-careers detail ${listedJob.realId} failed: ${error}`,
        );
      }
    }

    let urls: string[] = [];
    let htmlFailed = false;
    try {
      const listing = await fetchHtml(LISTING_URL);
      if (!listing.ok) throw new Error(`HTTP ${listing.status}`);
      urls = readCareersList(extractDetailUrls(listing.text)).rows;
    } catch (error) {
      htmlFailed = true;
      failedCount++;
      errors.push(`카카오페이 채용 페이지 목록: ${error}`);
    }

    const postings: Posting[] = [...apiPostings];
    for (const url of urls) {
      try {
        const detail = await fetchHtml(url);
        if (!detail.ok) {
          failedCount++;
          errors.push(
            `kakaopay detail ${url.match(/\/o\/[0-9]+/)?.[0] ?? url}: HTTP ${detail.status}`,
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
        errors.push(`kakaopay detail fetch failed: ${error}`);
      }
    }

    const message = `kakaopay: ${api.message}, kakao_api_candidates=${apiJobs.length}, greetinghr_detail_candidates=${urls.length}, accepted=${postings.length}, skipped=${skippedCount}, failed=${failedCount}`;
    return {
      postings,
      diagnostics: {
        source: "kakaopay",
        status:
          api.listingFailed && htmlFailed
            ? "failed"
            : failedCount > 0
              ? "partial"
              : "ok",
        listComplete: api.listComplete && !htmlFailed,
        collectedCount: postings.length,
        skippedCount,
        failedCount,
        discoveryModes: ["official-listing", "official-detail"],
        message,
      },
      errors,
    };
  },
};
