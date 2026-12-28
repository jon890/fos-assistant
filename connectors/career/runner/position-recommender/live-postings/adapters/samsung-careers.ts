import {
  keepUnreadPostings,
  missingCareerEvidence,
  readCareersList,
} from "./careers-list.ts";
import type {
  AdapterCollectionResult,
  Posting,
  SourceAdapter,
} from "../types.ts";
import { cleanDetail, classify, closeWindow, norm } from "../policy.ts";

const UA = "Mozilla/5.0 (fos-assistant position recommender)";
const HOST = "https://www.samsungcareers.com";
const LIST_URL = `${HOST}/hr/list.data`;
const DETAIL_URL = `${HOST}/recruit/detail.data`;
const TARGET_COMPANIES = ["C10CAA", "C10CAH", "C60"];

interface SamsungListItem {
  seq: string;
  company: string;
  title: string;
  period: string;
  tags: string[];
}

interface SamsungDetailItem {
  titleKr?: string;
  taskKr?: string;
  qlfctKr?: string;
  favorKr?: string;
  memoKr?: string;
  workPlaceKr?: string;
}

interface SamsungDetailResponse {
  success?: boolean;
  data?: {
    result?: {
      title?: string;
      startdate?: string;
      enddate?: string;
      cmpNameKr?: string;
      introKr?: string;
      qlfctKr?: string;
      processKr?: string;
      dd?: string | number;
    };
    items?: SamsungDetailItem[];
  };
}

async function fetchText(
  url: string,
  init?: RequestInit,
): Promise<{ ok: boolean; status: number; text: string }> {
  const r = await fetch(url, {
    ...init,
    headers: {
      "User-Agent": UA,
      "Accept-Language": "ko-KR,ko;q=0.9",
      ...(init?.headers ?? {}),
    },
    signal: AbortSignal.timeout(20_000),
  });
  return { ok: r.ok, status: r.status, text: await r.text() };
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
  return cleanDetail(
    decodeHtml(
      html
        .replace(/<script[\s\S]*?<\/script>/gi, " ")
        .replace(/<style[\s\S]*?<\/style>/gi, " ")
        .replace(/<[^>]+>/g, " "),
    ),
    3000,
  );
}

function parseListItems(html: string): SamsungListItem[] {
  const items: SamsungListItem[] = [];
  const re = /<li>\s*<div>([\s\S]*?)<\/div>\s*<\/li>/g;
  let match: RegExpExecArray | null;
  while ((match = re.exec(html)) !== null) {
    const block = match[1];
    const dataValue = block
      .match(/data-value="([0-9,]+)"/)?.[1]
      ?.replace(",", "");
    const company = cleanDetail(
      block.match(/<p class="company">([\s\S]*?)<\/p>/)?.[1] ?? "",
      120,
    );
    const title = cleanDetail(
      block.match(/<h3 class="title">([\s\S]*?)<\/h3>/)?.[1] ?? "",
      180,
    );
    const period = cleanDetail(
      block.match(/<span class="period">([\s\S]*?)<\/span>/)?.[1] ?? "",
      120,
    );
    const tags = [
      ...block.matchAll(/<span class="flag grey">([\s\S]*?)<\/span>/g),
    ]
      .map((m) => cleanDetail(m[1], 80))
      .filter(Boolean);
    if (dataValue && title)
      items.push({ seq: dataValue, company, title, period, tags });
  }
  return items;
}

async function fetchList(companyCode: string): Promise<{
  ok: boolean;
  status: number;
  items: SamsungListItem[];
  confirmsEmpty: boolean;
}> {
  const body = new URLSearchParams({
    currentPageNo: "1",
    intNo: "0",
    strVal: "",
    strTxt: "",
    strKey: "",
    strCompany: companyCode,
    strType: "B",
    strOrderBy: "",
    strEntity: "",
  });
  const res = await fetchText(LIST_URL, {
    method: "POST",
    headers: {
      "Content-Type": "application/x-www-form-urlencoded;charset=utf-8",
    },
    body,
  });
  return {
    ok: res.ok,
    status: res.status,
    items: res.ok ? parseListItems(res.text) : [],
    confirmsEmpty:
      res.ok &&
      /(?:검색\s*결과가\s*없|채용\s*공고가\s*없|공고가\s*(?:없|존재하지)|등록된\s*공고가\s*없)/.test(
        cleanDetail(res.text, 1500),
      ),
  };
}

async function fetchDetail(seq: string): Promise<SamsungDetailResponse | null> {
  const url = `${DETAIL_URL}?seqno=${encodeURIComponent(seq)}`;
  const res = await fetchText(url);
  if (!res.ok) return null;
  try {
    return JSON.parse(res.text) as SamsungDetailResponse;
  } catch {
    return null;
  }
}

function normalizeDate(raw: string | undefined): string {
  const value = norm(raw);
  const m = value.match(/^(\d{4})(\d{2})(\d{2})/);
  if (!m) return value;
  return `${m[1]}-${m[2]}-${m[3]}`;
}

function skillsFromText(text: string): string[] {
  const skills = [
    "Java",
    "Kotlin",
    "Spring",
    "Backend",
    "Server",
    "Cloud",
    "Kubernetes",
    "AI",
    "Data",
    "Platform",
    "Infra",
  ];
  const low = text.toLowerCase();
  return skills
    .filter((skill) => low.includes(skill.toLowerCase()))
    .slice(0, 12);
}

function readSamsungDetailText(detail: SamsungDetailResponse | null): string {
  const result = detail?.data?.result;
  const items = detail?.data?.items ?? [];
  return [
    result?.introKr,
    result?.qlfctKr,
    result?.processKr,
    ...items.flatMap((item) => [
      item.titleKr,
      item.taskKr,
      item.qlfctKr,
      item.favorKr,
      item.memoKr,
      item.workPlaceKr,
    ]),
  ]
    .map((v) => cleanDetail(v, 1200))
    .filter(Boolean)
    .join(" ");
}

function postingFromDetail(
  listItem: SamsungListItem,
  detail: SamsungDetailResponse | null,
  detailText: string,
): Posting {
  const result = detail?.data?.result;
  const items = detail?.data?.items ?? [];
  const title = norm(result?.title) || listItem.title;
  const company = norm(result?.cmpNameKr) || listItem.company || "Samsung";
  const fullText = `${company} ${title} ${listItem.tags.join(" ")} ${detailText}`;

  // 한 공고에 모집 직무가 여럿이면 모두 담는다. 맞는 직무가 있는지는 모델이 본다.
  const eachItem = (key: "taskKr" | "qlfctKr" | "favorKr", limit: number) =>
    items
      .filter((item) => item[key])
      .map((item) =>
        items.length > 1
          ? `[${norm(item.titleKr)}] ${cleanDetail(item[key], limit)}`
          : cleanDetail(item[key], limit),
      )
      .join(" ");
  const due =
    normalizeDate(result?.enddate) ||
    listItem.period.match(/~\s*([0-9.]+)/)?.[1]?.replace(/\./g, "-") ||
    "";
  return {
    source: "samsung-careers",
    discoveryMode: "official-listing",
    company,
    title,
    url: `${HOST}/hr/?no=${listItem.seq}`,
    identityHash: `samsung-careers:${listItem.seq}`,
    linkType: "direct_posting",
    postingStatus: "open",
    activeEvidence: `Samsung Careers official list.data/detail.data returned seq=${listItem.seq}`,
    openedAt:
      normalizeDate(result?.startdate) ||
      listItem.period.split("~")[0]?.trim() ||
      "",
    ...closeWindow(due),
    // 읽는 응답에 직무 분류가 없어 비운다. 회사마다 고정한 값은 비개발 공고에도 붙는다.
    category: "",
    summary: stripHtml(result?.introKr ?? `${company} 공식 채용공고`),
    tags: classify(fullText),
    skills: skillsFromText(fullText),
    dueTime: due,
    mainTasks: eachItem("taskKr", 650) || cleanDetail(detailText, 650),
    requirements: [cleanDetail(result?.qlfctKr, 650), eachItem("qlfctKr", 650)]
      .filter(Boolean)
      .join(" "),
    preferred: eachItem("favorKr", 500),
  };
}

export const samsungCareersAdapter: SourceAdapter = {
  id: "samsung-careers",
  name: "samsung-careers",
  async collect(): Promise<AdapterCollectionResult> {
    const postings: Posting[] = [];
    const errors: string[] = [];
    let collectedRaw = 0;
    let listComplete = true;
    let hasReadableList = false;
    let failedCount = 0;
    const unread: string[] = [];

    for (const companyCode of TARGET_COMPANIES) {
      try {
        const list = await fetchList(companyCode);
        if (!list.ok) throw new Error(`HTTP ${list.status}`);
        readCareersList(list.items, list.confirmsEmpty ? 0 : undefined);
        hasReadableList = true;
        collectedRaw += list.items.length;
        for (const item of list.items) {
          // fetchDetail 은 요청 실패와 파싱 실패에 null 을 돌려준다.
          // 그것을 skipped 로 세면 상세 API 가 전부 죽은 날도 오류 0건으로 보고된다.
          const detail = await fetchDetail(item.seq);
          if (!detail) {
            failedCount++;
            errors.push(
              `samsung-careers detail ${item.seq}: 응답을 읽지 못했다`,
            );
          }
          const body = readSamsungDetailText(detail);
          const title = norm(detail?.data?.result?.title) || item.title;
          const reason = detail && missingCareerEvidence(body, title);
          if (reason) {
            failedCount++;
            unread.push(`samsung-careers:${item.seq}`);
            errors.push(`samsung-careers detail ${item.seq}: ${reason}`);
            continue;
          }
          postings.push(postingFromDetail(item, detail, body));
        }
      } catch (error) {
        failedCount++;
        listComplete = false;
        errors.push(`samsung-careers 목록 ${companyCode}: ${error}`);
      }
    }

    return {
      postings,
      diagnostics: {
        source: "samsung-careers",
        status: !hasReadableList
          ? "failed"
          : failedCount > 0
            ? "partial"
            : "ok",
        listComplete,
        ...keepUnreadPostings(unread, failedCount, listComplete),
        // 원본 목록 건수는 message 의 raw 가 갖는다. 계약상 이 값은 넘긴 공고 수다.
        collectedCount: postings.length,
        skippedCount: 0,
        failedCount,
        discoveryModes: ["official-listing", "official-detail"],
        message: `samsung-careers diagnostics: target_companies=${TARGET_COMPANIES.join(",")}, raw=${collectedRaw}, accepted=${postings.length}, failed=${failedCount}`,
      },
      errors,
    };
  },
};
