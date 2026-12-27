import { missingCareerEvidence, stripCareerHtml } from "./careers-list.ts";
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

const UA = "Mozilla/5.0 (fos-assistant position recommender)";
const HOST = "https://recruit.navercorp.com";
// JSON API used for listing (HTML page renders cards via AJAX, not SSR).
const LIST_API = `${HOST}/rcrt/loadJobList.do`;
const LISTING_PAGE = `${HOST}/rcrt/list.do`;
const PAGE_SIZE = 10;
const MAX_PAGES = 20;
const MAX_DETAIL_FETCH = 40;

interface NaverListItem {
  annoId: number;
  annoSubject: string;
  empTypeCdNm?: string;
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

function accessDenied(status: number): boolean {
  return [401, 403, 429, 451].includes(status);
}

async function fetchJobListPage(page: number, onAccessDenied: () => void) {
  // 채용 화면의 더보기와 같이 첫 공고의 위치를 0부터 센다.
  const firstIndex = (page - 1) * PAGE_SIZE;
  const r = await fetch(`${LIST_API}?firstIndex=${firstIndex}`, {
    headers: {
      "User-Agent": UA,
      Accept: "application/json, text/javascript, */*; q=0.01",
      "X-Requested-With": "XMLHttpRequest",
      Referer: LISTING_PAGE,
    },
    signal: AbortSignal.timeout(20_000),
  });
  if (accessDenied(r.status)) onAccessDenied();
  if (!r.ok) throw new Error(`loadJobList.do HTTP ${r.status}`);
  const data = (await r.json()) as {
    result?: string;
    totalSize?: number;
    list?: NaverListItem[];
  };
  if (
    data?.result !== "Y" ||
    !Array.isArray(data.list) ||
    typeof data.totalSize !== "number" ||
    !Number.isSafeInteger(data.totalSize) ||
    data.totalSize < 0
  ) {
    throw new Error("목록 응답의 꼴이 다르다");
  }
  return {
    rows: data.list,
    totalCount: data.totalSize,
    totalPages: Math.ceil(data.totalSize / PAGE_SIZE),
  };
}

function htmlText(html: string): string {
  // The detail page navigation menu includes ALL job category names ("Frontend Android iOS Backend ..."),
  // which would make every posting look like a tech role to isTargetRole().
  // Extract only the job-description section (detail_wrap div → site_wrap/body) to avoid nav contamination.
  const detailWrapIdx = html.indexOf('class="detail_wrap"');
  const siteWrapIdx = html.indexOf('class="site_wrap"');
  const bodyEndIdx = html.indexOf("</body>");
  const contentEnd =
    siteWrapIdx !== -1
      ? siteWrapIdx
      : bodyEndIdx !== -1
        ? bodyEndIdx
        : html.length;
  const content =
    detailWrapIdx !== -1 && contentEnd > detailWrapIdx
      ? html.slice(detailWrapIdx, contentEnd)
      : html;
  return cleanDetail(stripCareerHtml(content), 6000);
}

function decodeHtml(text: string): string {
  return text
    .replace(/&amp;/g, "&")
    .replace(/&lt;/g, "<")
    .replace(/&gt;/g, ">")
    .replace(/&quot;/g, '"')
    .replace(/&#39;/g, "'");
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
    "Kubernetes",
    "Python",
    "LLM",
    "AI",
    "Search",
    "Platform",
  ];
  const low = text.toLowerCase();
  return skills
    .filter((skill) => low.includes(skill.toLowerCase()))
    .slice(0, 12);
}

function postingFromAnnouncement(
  item: { id: string; title: string },
  body: string | undefined,
): Posting | null {
  const title = item.title;
  const text = body ?? "";
  const fullText = `${title} ${text}`;
  if (!title) return null;
  if (isContractRole(title)) return null;
  if (isNonTargetTitle(title)) return null;
  if (!isTargetRole(fullText)) return null;

  const dueRaw =
    text.match(/Application period\s*([0-9.\-~\s:]+)/i)?.[1] ??
    text.match(/접수기간\s*([0-9.\-~\s:]+)/)?.[1] ??
    "";
  const url = `${HOST}/rcrt/view.do?annoId=${item.id}&lang=ko`;
  return {
    source: "naver-careers",
    discoveryMode: body === undefined ? "official-listing" : "official-detail",
    company: "NAVER",
    title,
    url,
    identityHash: `naver-careers:${item.id}`,
    linkType: "direct_posting",
    postingStatus: "open",
    activeEvidence:
      body === undefined
        ? "NAVER Careers 공식 목록에서 공고를 확인했다"
        : "NAVER Careers list page renders this announcement and detail page is public",
    openedAt: "",
    ...closeWindow(""),
    category: "Tech",
    summary: "NAVER Careers 공식 공고",
    tags: classify(fullText),
    skills: skillsFromText(fullText),
    dueTime: norm(dueRaw),
    mainTasks: cleanDetail(
      text.match(
        /Responsibilities([\s\S]*?)(Qualifications|Required|Preferred|지원자격|필요역량)/i,
      )?.[1] ?? text,
      650,
    ),
    requirements: cleanDetail(
      text.match(
        /(Qualifications|Required|지원자격|필요역량)([\s\S]*?)(Preferred|우대사항|전형절차|Application)/i,
      )?.[2] ?? "",
      650,
    ),
    preferred: cleanDetail(
      text.match(
        /(Preferred|우대사항)([\s\S]*?)(전형절차|Application|기타)/i,
      )?.[2] ?? "",
      500,
    ),
  };
}

export const naverCareersAdapter: SourceAdapter = {
  id: "naver-careers",
  name: "naver-careers",
  async collect(): Promise<AdapterCollectionResult> {
    let blocked = false;
    const listing = await readPagedCareers(
      MAX_PAGES,
      (page) =>
        fetchJobListPage(page, () => {
          blocked = true;
        }),
      (item) =>
        Number.isSafeInteger(item?.annoId) &&
        typeof item.annoSubject === "string" &&
        item.annoSubject.trim()
          ? item.annoId
          : undefined,
    );
    const errors = listing.errors.map((error) => `naver-careers ${error}`);
    const rawItems = listing.rows.map((item) => ({
      id: String(item.annoId),
      title: decodeHtml(item.annoSubject),
      empType: typeof item.empTypeCdNm === "string" ? item.empTypeCdNm : "",
    }));

    // Pre-filter obvious non-candidates from API metadata before fetching detail pages.
    const filtered = rawItems.filter((item) => {
      if (/인턴|intern/i.test(item.empType)) return false;
      if (/계약|contract/i.test(item.empType)) return false;
      return true;
    });

    const items = filtered.slice(0, MAX_DETAIL_FETCH);

    const postings: Posting[] = [];
    let skippedCount = 0;
    let failedCount = listing.failedCount;

    for (const item of items) {
      const url = `${HOST}/rcrt/view.do?annoId=${item.id}&lang=ko`;
      try {
        // 차단되면 같은 사이트를 다시 부르지 않고 목록 제목 근거만 남긴다.
        const detail = blocked ? undefined : await fetchHtml(url);
        if (detail && !detail.ok) {
          blocked = accessDenied(detail.status);
          failedCount++;
          errors.push(`naver-careers detail ${item.id}: HTTP ${detail.status}`);
          if (!blocked) continue;
        }
        const body = detail?.ok ? htmlText(detail.text) : undefined;
        const posting = postingFromAnnouncement(item, body);
        if (posting) postings.push(posting);
        else {
          const reason =
            body === undefined
              ? undefined
              : missingCareerEvidence(body, item.title);
          if (reason) throw new Error(`공고 ${item.id}: ${reason}`);
          skippedCount++;
        }
      } catch (error) {
        failedCount++;
        errors.push(`naver-careers detail fetch failed: ${error}`);
      }
    }

    const message = `naver-careers diagnostics: ${listing.message}, detail_candidates=${items.length}, accepted=${postings.length}, skipped=${skippedCount}, failed=${failedCount}`;
    naverCareersAdapter.note = message;
    return {
      postings,
      diagnostics: {
        source: "naver-careers",
        status: listing.listingFailed
          ? "failed"
          : failedCount > 0
            ? "partial"
            : "ok",
        listComplete:
          listing.listComplete && !blocked && items.length === filtered.length,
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
