// 우아한형제들 채용 수집기.
// 채용 사이트는 SPA라 HTML에 공고가 없지만, 화면이 쓰는 /w1/recruits API가 공개돼 있어 이걸 단일 출처로 쓴다.
import type {
  AdapterCollectionResult,
  Posting,
  SourceAdapter,
} from "../types.ts";
import {
  cleanDetail,
  classify,
  closeWindow,
  extractPostingRoleDuties,
  isContractRole,
  isNonTargetTitle,
  isTargetRole,
} from "../policy.ts";

const UA = "Mozilla/5.0 (fos-assistant position recommender)";
const HOST = "https://career.woowahan.com";
const PAGE_SIZE = 200;
const MAX_PAGES = 20;
// 사람이 여는 화면 경로. API의 recruitNumber를 그대로 쓴다.
const PUBLIC_URL = (recruitNumber: string) =>
  `${HOST}/recruitment/${recruitNumber}/detail`;

interface WoowaRecruit {
  recruitSeq: number;
  recruitNumber?: string;
  recruitName?: string;
  recruitOpenDate?: string;
  recruitEndDate?: string;
  recruitContents?: string | null;
}

interface WoowaListResponse {
  code?: string;
  data?: {
    pageNumber: number;
    totalPageNumber: number;
    totalSize: number;
    list: WoowaRecruit[];
  };
}

async function fetchJson<T>(url: string): Promise<T> {
  const response = await fetch(url, {
    headers: { "User-Agent": UA, Accept: "application/json" },
    signal: AbortSignal.timeout(20_000),
  });
  if (!response.ok) throw new Error(`HTTP ${response.status}`);
  return (await response.json()) as T;
}

async function readWoowahanList() {
  const recruits = new Map<string, WoowaRecruit>();
  let expectedTotal: number | undefined;
  let expectedPages: number | undefined;
  for (let page = 0; page < MAX_PAGES; page++) {
    const response = await fetchJson<WoowaListResponse>(
      `${HOST}/w1/recruits?page=${page}&size=${PAGE_SIZE}`,
    );
    const data = response?.data;
    if (
      response?.code !== "2000" ||
      !data ||
      !Array.isArray(data.list) ||
      data.pageNumber !== page + 1 ||
      !Number.isSafeInteger(data.totalSize) ||
      data.totalSize < 0 ||
      !Number.isSafeInteger(data.totalPageNumber) ||
      data.totalPageNumber < 0
    ) {
      throw new Error("목록 응답의 꼴이 다르다");
    }
    if (
      page === 0 &&
      data.totalSize === 0 &&
      data.totalPageNumber <= 1 &&
      data.list.length === 0
    ) {
      return { list: [], listComplete: true };
    }
    if (data.list.length === 0) throw new Error("목록이 비어 있다");
    if (data.totalSize === 0 || data.totalPageNumber === 0)
      throw new Error("공고가 있지만 전체 건수나 쪽 수가 0이다");
    expectedTotal ??= data.totalSize;
    expectedPages ??= data.totalPageNumber;
    if (
      data.totalSize !== expectedTotal ||
      data.totalPageNumber !== expectedPages
    )
      throw new Error("쪽마다 전체 건수나 쪽 수가 다르다");
    for (const recruit of data.list) {
      if (
        typeof recruit?.recruitNumber !== "string" ||
        !recruit.recruitNumber.trim() ||
        typeof recruit.recruitName !== "string" ||
        !recruit.recruitName.trim()
      ) {
        throw new Error("목록 공고에 식별자나 제목이 없다");
      }
      recruits.set(recruit.recruitNumber, recruit);
    }
    if (page + 1 >= data.totalPageNumber) {
      if (recruits.size !== expectedTotal)
        throw new Error("읽은 공고 수와 전체 건수가 다르다");
      return { list: [...recruits.values()], listComplete: true };
    }
  }
  return { list: [...recruits.values()], listComplete: false };
}

/** 상시 채용은 종료일이 9999-12-31로 들어온다. 그대로 쓰면 마감일 오표기가 된다. */
export function normalizeCloseDate(recruitEndDate: string | undefined): string {
  const raw = (recruitEndDate ?? "").slice(0, 10);
  if (!raw) return "";
  const year = Number(raw.slice(0, 4));
  if (!Number.isFinite(year) || year > 2100) return "";
  return raw;
}

function htmlToText(html: string): string {
  return cleanDetail(
    html
      .replace(/<script[\s\S]*?<\/script>/gi, " ")
      .replace(/<style[\s\S]*?<\/style>/gi, " ")
      .replace(/<[^>]+>/g, "\n")
      .replace(/&nbsp;/g, " ")
      .replace(/&amp;/g, "&")
      .replace(/&lt;/g, "<")
      .replace(/&gt;/g, ">"),
    8000,
  );
}

function section(text: string, start: RegExp, stop: RegExp, max = 650): string {
  const startMatch = text.match(start);
  if (!startMatch || startMatch.index === undefined) return "";
  const rest = text.slice(startMatch.index + startMatch[0].length);
  const stopMatch = rest.match(stop);
  return cleanDetail(
    rest.slice(0, stopMatch?.index ?? Math.min(rest.length, 1800)),
    max,
  );
}

function skillsFromText(text: string): string[] {
  const known = [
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
    "MSA",
    "AI",
    "LLM",
    "ML",
    "Gradle",
  ];
  const lower = text.toLowerCase();
  return known
    .filter((skill) => lower.includes(skill.toLowerCase()))
    .slice(0, 12);
}

export function parseWoowahanRecruit(
  recruit: WoowaRecruit,
  contents: string,
): Posting | null {
  const title = cleanDetail(recruit.recruitName ?? "", 160);
  const recruitNumber = recruit.recruitNumber ?? "";
  if (!title || !recruitNumber) return null;

  const body = htmlToText(contents);
  const fullText = `${title} ${body}`;
  if (isContractRole(title)) return null;
  if (isNonTargetTitle(title)) return null;
  // 제목이 `Server(배차시스템)`처럼 도메인만 담고 스택을 안 적는 경우가 있어 본문까지 함께 본다.
  if (!isTargetRole(fullText)) return null;

  const closesAt = normalizeCloseDate(recruit.recruitEndDate);
  return {
    source: "woowahan-careers",
    discoveryMode: "official-listing",
    company: "우아한형제들",
    title,
    url: PUBLIC_URL(recruitNumber),
    identityHash: `woowahan-careers:${recruitNumber}`,
    linkType: "direct_posting",
    postingStatus: "open",
    activeEvidence: `우아한형제들 공식 채용 API가 ${recruitNumber}를 진행 중 공고로 반환`,
    openedAt: (recruit.recruitOpenDate ?? "").slice(0, 10),
    ...closeWindow(closesAt),
    category: "기술",
    summary: "우아한형제들 공식 채용 공고",
    tags: classify(fullText),
    skills: skillsFromText(fullText),
    dueTime: closesAt,
    mainTasks: extractPostingRoleDuties(
      body,
      /\[업무내용\]|업무\s*내용|주요\s*업무|담당\s*업무/i,
    ),
    requirements: section(
      body,
      /\[지원자격\]|지원\s*자격|자격\s*요건/i,
      /\[우대사항\]|우대\s*사항|\[개발환경\]|전형\s*절차/i,
    ),
    preferred: section(
      body,
      /\[우대사항\]|우대\s*사항/i,
      /\[개발환경\]|개발\s*환경|전형\s*절차|꼭\s*읽어/i,
      500,
    ),
  };
}

/**
 * 목록 응답에는 recruitContents가 비어 있어 직무를 본문으로 판정하지 못한다.
 * 알려진 비기술 제목만 빼고 상세를 받는다. 제목만으로 직무를 모르는 공고도 상세에서 판정한다.
 */
export function woowahanListCandidates<T extends { recruitName?: string }>(
  list: T[],
): T[] {
  return list.filter((recruit) => {
    const name = recruit.recruitName ?? "";
    return Boolean(name) && !isNonTargetTitle(name);
  });
}

export const woowahanCareersAdapter: SourceAdapter = {
  id: "woowahan-careers",
  name: "woowahan-careers",
  async collect(): Promise<AdapterCollectionResult> {
    const errors: string[] = [];
    let listing: Awaited<ReturnType<typeof readWoowahanList>>;
    try {
      listing = await readWoowahanList();
    } catch (error) {
      const message = `woowahan-careers listing: ${error}`;
      return {
        postings: [],
        diagnostics: {
          source: "woowahan-careers",
          status: "failed",
          listComplete: false,
          collectedCount: 0,
          skippedCount: 0,
          failedCount: 1,
          discoveryModes: ["official-listing"],
          message,
        },
        errors: [message],
      };
    }

    const { list, listComplete } = listing;
    const candidates = woowahanListCandidates(list);

    const postings: Posting[] = [];
    let failedCount = 0;
    let skippedCount = list.length - candidates.length;
    for (const recruit of candidates) {
      try {
        const detail = await fetchJson<{ code?: string; data?: WoowaRecruit }>(
          `${HOST}/w1/recruits/${recruit.recruitNumber}`,
        );
        const item = detail?.data;
        if (
          detail?.code !== "2000" ||
          !item ||
          item.recruitNumber !== recruit.recruitNumber ||
          typeof item.recruitName !== "string" ||
          !item.recruitName.trim()
        ) {
          throw new Error("상세 응답의 꼴이 다르다");
        }
        if (
          typeof item.recruitContents !== "string" ||
          !item.recruitContents.trim()
        ) {
          throw new Error("본문이 없다");
        }
        const posting = parseWoowahanRecruit(item, item.recruitContents);
        if (posting) postings.push(posting);
        else skippedCount++;
      } catch (error) {
        failedCount++;
        errors.push(
          `woowahan-careers detail ${recruit.recruitNumber}: ${error}`,
        );
      }
    }

    return {
      postings,
      diagnostics: {
        source: "woowahan-careers",
        status: failedCount > 0 ? "partial" : "ok",
        listComplete,
        collectedCount: postings.length,
        skippedCount,
        failedCount,
        discoveryModes: ["official-listing", "official-detail"],
        message: `woowahan-careers diagnostics: listing_jobs=${list.length}, detail_candidates=${candidates.length}, accepted=${postings.length}, skipped=${skippedCount}, failed=${failedCount}, complete=${listComplete}`,
      },
      errors,
    };
  },
};
