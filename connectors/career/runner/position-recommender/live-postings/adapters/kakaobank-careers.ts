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
  isNonTargetTitle,
  isTargetRole,
  norm,
} from "../policy.ts";

const HOST = "https://recruit.kakaobank.com";
const NOTICE_API = `${HOST}/api/notices`;
const PAGE_SIZE = 100;
/** 응답의 전체 쪽 수가 잘못 와도 끝없이 부르지 않게 하는 한도 */
const MAX_PAGES = 20;

interface RecruitNotice {
  recruitNoticeSn: number;
  recruitNoticeName: string;
  recruitClassName: string;
  receiveStartDatetime: string;
  receiveEndDatetime: string;
}

async function fetchJson(
  url: string,
  init?: RequestInit,
): Promise<{ ok: boolean; status: number; data: unknown }> {
  const response = await fetch(url, {
    ...init,
    headers: {
      "Content-Type": "application/json",
      Accept: "application/json",
      ...(init?.headers ?? {}),
    },
    signal: AbortSignal.timeout(20_000),
  });
  return {
    ok: response.ok,
    status: response.status,
    data: response.ok ? await response.json() : null,
  };
}

export function readKakaoBankNotices(
  readPage: (pageNumber: number) => Promise<{
    ok: boolean;
    status: number;
    data: unknown;
  }>,
) {
  return readPagedCareers(
    MAX_PAGES,
    async (pageNumber) => {
      const page = await readPage(pageNumber);
      if (!page.ok) throw new Error(`HTTP ${page.status}`);
      const { list, paging } = (page.data ?? {}) as {
        list?: RecruitNotice[];
        paging?: {
          pageNumber?: number;
          totalPages?: number;
          totalElements?: number;
        };
      };
      const { totalElements, totalPages } = paging ?? {};
      if (
        !Array.isArray(list) ||
        paging?.pageNumber !== pageNumber ||
        typeof totalPages !== "number" ||
        !Number.isSafeInteger(totalPages) ||
        totalPages < 0 ||
        typeof totalElements !== "number" ||
        !Number.isSafeInteger(totalElements) ||
        totalElements < 0
      ) {
        throw new Error("목록 응답의 꼴이 다르다");
      }
      return { rows: list, totalCount: totalElements, totalPages };
    },
    (notice) => {
      if (
        !Number.isSafeInteger(notice?.recruitNoticeSn) ||
        typeof notice.recruitNoticeName !== "string" ||
        !notice.recruitNoticeName.trim()
      ) {
        return undefined;
      }
      return notice.recruitNoticeSn;
    },
  );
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

function section(
  text: string,
  start: string,
  ends: string[],
  limit: number,
): string {
  const end = ends.join("|");
  return cleanDetail(
    text.match(new RegExp(`${start}([\\s\\S]*?)(?:${end})`))?.[1] ?? "",
    limit,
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
    "Oracle",
    "Kafka",
    "Redis",
    "AWS",
    "Kubernetes",
    "Python",
    "DevOps",
    "API",
    "AI",
    "LLM",
  ];
  const lower = text.toLowerCase();
  return skills
    .filter((skill) => lower.includes(skill.toLowerCase()))
    .slice(0, 12);
}

export function parseKakaoBankPosting(
  notice: RecruitNotice,
  html: string,
): Posting | null {
  const text = htmlText(html);
  const title = norm(notice.recruitNoticeName);
  const fullText = `${title} ${notice.recruitClassName} ${text}`;
  if (!title || !text) return null;
  if (
    isContractRole(title) ||
    isNonTargetTitle(title) ||
    !isTargetRole(fullText)
  )
    return null;
  const url = `${HOST}/jobs/${notice.recruitNoticeSn}`;
  return {
    source: "kakaobank-careers",
    discoveryMode: "official-detail",
    company: "카카오뱅크",
    title,
    url,
    identityHash: `kakaobank-careers:${notice.recruitNoticeSn}`,
    linkType: "direct_posting",
    postingStatus: "open",
    activeEvidence: `KakaoBank official recruits API lists notice ${notice.recruitNoticeSn} with an active receipt window`,
    openedAt: notice.receiveStartDatetime,
    ...closeWindow(notice.receiveEndDatetime),
    category: notice.recruitClassName,
    summary: "카카오뱅크 공식 영입 공고",
    tags: classify(fullText),
    skills: skillsFromText(fullText),
    dueTime: notice.receiveEndDatetime,
    mainTasks: section(
      text,
      "(?:담당할\\s*업무|주요\\s*업무)",
      ["필수\\s*경험", "자격\\s*요건", "우대사항"],
      650,
    ),
    requirements: section(
      text,
      "(?:필수\\s*경험과\\s*역량|자격\\s*요건)",
      ["우대사항", "근무\\s*관련\\s*정보"],
      650,
    ),
    preferred: section(
      text,
      "우대사항",
      ["근무\\s*관련\\s*정보", "지원\\s*관련\\s*정보"],
      500,
    ),
  };
}

export const kakaobankCareersAdapter: SourceAdapter = {
  id: "kakaobank-careers",
  name: "kakaobank-careers",
  async collect(): Promise<AdapterCollectionResult> {
    const listing = await readKakaoBankNotices((pageNumber) =>
      fetchJson(`${NOTICE_API}/search`, {
        method: "POST",
        body: JSON.stringify({
          receiptFilterType: "ONGOING",
          pageNumber,
          pageSize: PAGE_SIZE,
        }),
      }),
    );
    const { rows: list, listComplete, listingFailed } = listing;
    const errors = listing.errors.map((error) => `kakaobank-careers ${error}`);
    const postings: Posting[] = [];
    let skippedCount = 0;
    let failedCount = listing.failedCount;
    for (const notice of list) {
      try {
        const detail = await fetchJson(
          `${NOTICE_API}/${notice.recruitNoticeSn}`,
        );
        if (!detail.ok) {
          failedCount++;
          errors.push(
            `kakaobank-careers detail ${notice.recruitNoticeSn}: HTTP ${detail.status}`,
          );
          continue;
        }
        // 상세 화면의 HTML 에는 본문이 없다. 화면이 부르는 이 응답에만 있다.
        const contents = (detail.data as { contents?: unknown } | null)
          ?.contents;
        if (typeof contents !== "string" || !contents.trim()) {
          failedCount++;
          errors.push(
            `kakaobank-careers detail ${notice.recruitNoticeSn}: 본문이 없다`,
          );
          continue;
        }
        const posting = parseKakaoBankPosting(notice, contents);
        if (posting) postings.push(posting);
        else skippedCount++;
      } catch (error) {
        failedCount++;
        errors.push(`kakaobank-careers detail fetch failed: ${error}`);
      }
    }
    return {
      postings,
      diagnostics: {
        source: "kakaobank-careers",
        status: listingFailed ? "failed" : failedCount > 0 ? "partial" : "ok",
        listComplete,
        collectedCount: postings.length,
        skippedCount,
        failedCount,
        discoveryModes: ["official-listing", "official-detail"],
        message: `kakaobank-careers: ${listing.message}, accepted=${postings.length}, skipped=${skippedCount}, failed=${failedCount}, complete=${listComplete}`,
      },
      errors,
    };
  },
};
