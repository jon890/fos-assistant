import type {
  AdapterCollectionResult,
  Posting,
  SourceAdapter,
} from "../types.ts";
import {
  cleanDetail,
  classify,
  closeWindow,
  hasKeyword,
  isIneligibleEmployment,
  isNonTargetTitle,
  isTargetRole,
  norm,
} from "../policy.ts";
import { readPageText, readPostingSections } from "../posting-sections.ts";

const UA = "Mozilla/5.0 (fos-assistant position recommender)";
const HOST = "https://www.skcareers.com";
const LIST_URL = `${HOST}/Recruit/GetRecruitList`;
const TARGET_COMPANIES = [
  "SK inc.(AX)",
  "SK주식회사(AX)",
  "SK telecom",
  "SK텔레콤",
  "Tmap Mobility",
  "티맵모빌리티",
  "SK planet",
  "SK플래닛",
];
const EXCLUDED_WORKING_TYPES = [
  "Contract",
  "Intern",
  "Temporary",
  "계약",
  "촉탁",
  "인턴",
];
const PHYSICAL_INFRA_TITLE_KEYWORDS = [
  "기계/공조",
  "공조설비",
  "MEP",
  "전기/통신",
  "네트워크 구축 TA",
];

interface SkListResponse {
  success?: boolean;
  totalCount?: number;
  list?: SkJob[];
}

interface SkJob {
  noticeID?: string;
  title?: string;
  jobRole?: string;
  recruitType?: string;
  workingType?: string;
  workingArea?: string;
  remainDay?: number;
  corpName?: string;
  start?: string;
  end?: string;
}

async function fetchText(
  url: string,
  init?: RequestInit,
): Promise<{ ok: boolean; status: number; text: string }> {
  const r = await fetch(url, {
    ...init,
    headers: {
      "User-Agent": UA,
      "Accept-Language": "ko-KR,ko;q=0.9,en-US;q=0.8,en;q=0.7",
      Referer: `${HOST}/Recruit`,
      ...(init?.headers ?? {}),
    },
    signal: AbortSignal.timeout(20_000),
  });
  return { ok: r.ok, status: r.status, text: await r.text() };
}

async function fetchList(): Promise<SkListResponse> {
  const body = new URLSearchParams({
    sort: "0",
    searchText: "",
    corpCode: "",
    jobRole: "",
    recruitType: "",
    workingType: "",
    workingRegion: "",
  });
  const res = await fetchText(LIST_URL, {
    method: "POST",
    headers: {
      "Content-Type": "application/x-www-form-urlencoded; charset=UTF-8",
      "X-Requested-With": "XMLHttpRequest",
    },
    body,
  });
  if (!res.ok) throw new Error(`HTTP ${res.status}`);
  return JSON.parse(res.text) as SkListResponse;
}

async function fetchDetailHtml(noticeId: string): Promise<string> {
  const res = await fetchText(
    `${HOST}/Recruit/Detail/${encodeURIComponent(noticeId)}`,
  );
  if (!res.ok) throw new Error(`HTTP ${res.status}`);
  return res.text;
}

function normalizeSkDate(raw: string | undefined): string {
  const value = norm(raw);
  const m = value.match(/([A-Za-z]+)\s+([0-9]{1,2}),\s+([0-9]{4})/);
  if (!m) return value;
  const months: Record<string, string> = {
    january: "01",
    february: "02",
    march: "03",
    april: "04",
    may: "05",
    june: "06",
    july: "07",
    august: "08",
    september: "09",
    october: "10",
    november: "11",
    december: "12",
  };
  return `${m[3]}-${months[m[1].toLowerCase()] ?? "01"}-${m[2].padStart(2, "0")}`;
}

function normalizeDate(raw: string | undefined): string {
  const value = norm(raw);
  const korean = value.match(/([0-9]{4})년\s*([0-9]{1,2})월\s*([0-9]{1,2})일/);
  if (korean)
    return `${korean[1]}-${korean[2].padStart(2, "0")}-${korean[3].padStart(2, "0")}`;
  return normalizeSkDate(value);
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
    "SRE",
    "LLM",
  ];
  const low = text.toLowerCase();
  return skills
    .filter((skill) => low.includes(skill.toLowerCase()))
    .slice(0, 12);
}

/** 목록의 값만으로 대상 공고를 고른다. 상세 페이지의 글은 `detailHtml` 에서만 담고, 못 읽었으면 비워 둔다. */
export function parseSkPosting(job: SkJob, detailHtml: string): Posting | null {
  const id = norm(job.noticeID);
  const title = cleanDetail(job.title, 180);
  const company = cleanDetail(job.corpName, 120);
  if (!id || !title || !company) return null;
  if (
    !TARGET_COMPANIES.some((target) =>
      company.toLowerCase().includes(target.toLowerCase()),
    )
  )
    return null;
  if (
    EXCLUDED_WORKING_TYPES.some((type) =>
      norm(job.workingType).toLowerCase().includes(type.toLowerCase()),
    )
  )
    return null;
  if (Number(job.remainDay ?? 0) < 0) return null;
  if (PHYSICAL_INFRA_TITLE_KEYWORDS.some((keyword) => title.includes(keyword)))
    return null;

  const roleText = `${company} ${title} ${job.jobRole ?? ""} ${job.recruitType ?? ""} ${job.workingType ?? ""}`;
  if (isIneligibleEmployment(title, job.workingType)) return null;
  if (isNonTargetTitle(title)) return null;
  if (
    !isTargetRole(roleText) &&
    !hasKeyword(roleText, [
      "software engineering",
      "sre",
      "cloud-native",
      "platform",
    ])
  )
    return null;

  const fullText = `${company} ${title} ${job.jobRole ?? ""} ${job.recruitType ?? ""} ${job.workingType ?? ""} ${readPageText(detailHtml)}`;
  const due = normalizeDate(job.end);
  return {
    source: "sk-careers",
    discoveryMode: "official-listing",
    company,
    title,
    employmentType: job.workingType || undefined,
    url: `${HOST}/Recruit/Detail/${id}`,
    identityHash: `sk-careers:${id}`,
    linkType: "direct_posting",
    postingStatus: "open",
    activeEvidence: `SK Careers official GetRecruitList returned noticeID=${id}`,
    openedAt: normalizeDate(job.start),
    ...closeWindow(due),
    category: norm(job.jobRole),
    summary: `${norm(job.workingArea)} / ${norm(job.workingType)}`,
    tags: classify(fullText),
    skills: skillsFromText(fullText),
    dueTime: due,
    ...readPostingSections(detailHtml, title),
  };
}

export const skCareersAdapter: SourceAdapter = {
  id: "sk-careers",
  name: "sk-careers",
  async collect(): Promise<AdapterCollectionResult> {
    const errors: string[] = [];
    let rawCount = 0;
    let skippedCount = 0;
    let failedCount = 0;
    const postings: Posting[] = [];

    try {
      const data = await fetchList();
      if (!data.success)
        throw new Error("SK Careers list returned success=false");
      const jobs = data.list ?? [];
      rawCount = jobs.length;
      for (const job of jobs) {
        try {
          if (!parseSkPosting(job, "")) {
            skippedCount++;
            continue;
          }
          let detailHtml = "";
          try {
            detailHtml = await fetchDetailHtml(norm(job.noticeID));
          } catch (error) {
            failedCount++;
            errors.push(`sk-careers detail ${job.noticeID ?? ""}: ${error}`);
          }
          const posting = parseSkPosting(job, detailHtml);
          if (!posting) continue;
          if (detailHtml && !posting.mainTasks && !posting.requirements)
            errors.push(
              `sk-careers detail ${job.noticeID ?? ""}: 업무와 자격을 찾지 못했다`,
            );
          postings.push(posting);
        } catch (error) {
          failedCount++;
          errors.push(`sk-careers parse ${job.noticeID ?? ""}: ${error}`);
        }
      }
    } catch (error) {
      failedCount++;
      errors.push(`sk-careers list failed: ${error}`);
    }

    return {
      postings,
      diagnostics: {
        source: "sk-careers",
        status: failedCount > 0 ? "partial" : "ok",
        // 원본 목록 건수는 message 의 raw 가 갖는다. 계약상 이 값은 넘긴 공고 수다.
        collectedCount: postings.length,
        skippedCount,
        failedCount,
        discoveryModes: ["official-listing", "official-detail"],
        message: `sk-careers diagnostics: raw=${rawCount}, accepted=${postings.length}, skipped=${skippedCount}, failed=${failedCount}`,
      },
      errors,
    };
  },
};
