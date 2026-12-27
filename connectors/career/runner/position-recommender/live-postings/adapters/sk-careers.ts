import { failedCareersList, readCareersList } from "./careers-list.ts";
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
import {
  type PostingSections,
  readPageText,
  readPostingSections,
} from "../posting-sections.ts";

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

/** 본문 상자의 큰 절. 그 안의 "담당 업무" 나 "우대사항" 같은 작은 제목으로는 절을 바꾸지 않는다. */
const FORM_SECTIONS: readonly [keyof PostingSections, RegExp][] = [
  ["mainTasks", /^이런 일을 합니다/],
  ["requirements", /^이런 분과 함께/],
  ["preferred", /^이런 경험이 있다면/],
];

/** 본문 상자의 안쪽 HTML 이다. 공고 제목과 단추, 비슷한 공고는 이 상자 밖에 있다. */
function detailContent(html: string): string {
  const page = html.replace(/<!--[\s\S]*?-->/g, " ");
  const open =
    /<div\b[^>]*class=["'][^"']*\bdetail-content-wrapper\b[^"']*["'][^>]*>/i.exec(
      page,
    );
  if (!open) return "";
  const inner = page.slice(open.index + open[0].length);
  let depth = 1;
  for (const tag of inner.matchAll(/<(\/?)div\b[^>]*>/gi)) {
    depth += tag[1] ? -1 : 1;
    if (depth === 0) return inner.slice(0, tag.index);
  }
  return inner;
}

/**
 * 폼으로 쓴 공고는 큰 절로만 나누고, 그 구조가 없는 페이지만 줄 제목으로 나눈다.
 * 업무 큰 절의 이름을 몰라도 자격이 있으면, 아는 첫 절 앞의 글을 업무로 둔다.
 */
function readSkSections(html: string, title: string): PostingSections {
  const content = detailContent(html);
  const parts = content.split(
    /<h2\b[^>]*class=["'][^"']*\bdetail-content-title\b[^"']*["'][^>]*>([\s\S]*?)<\/h2>/i,
  );
  const sections = { mainTasks: "", requirements: "", preferred: "" };
  const intro = [readPageText(parts[0])];
  let beforeSections = true;
  // split 은 제목 앞의 글 다음에 제목과 그 절의 글을 번갈아 준다.
  for (let index = 1; index < parts.length; index += 2) {
    const name = readPageText(parts[index]);
    const kind = FORM_SECTIONS.find(([, pattern]) => pattern.test(name))?.[0];
    const text = readPageText(parts[index + 1]);
    if (kind) {
      sections[kind] = text;
      beforeSections = false;
    } else if (beforeSections) intro.push(name, text);
  }
  if (!sections.mainTasks && sections.requirements)
    sections.mainTasks = intro.filter(Boolean).join(" ");
  return sections.mainTasks || sections.requirements
    ? sections
    : readPostingSections(content || html, title, {
        bodyOnly: Boolean(content),
      });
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

  const sections = readSkSections(detailHtml, title);
  // 페이지 전체를 읽으면 비슷한 공고의 기술 이름이 섞이고, 그 목록이 바뀔 때마다 내용 해시도 바뀐다.
  const fullText = `${company} ${title} ${job.jobRole ?? ""} ${job.recruitType ?? ""} ${job.workingType ?? ""} ${Object.values(sections).join(" ")}`;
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
    ...sections,
  };
}

export const skCareersAdapter: SourceAdapter = {
  id: "sk-careers",
  name: "sk-careers",
  async collect(): Promise<AdapterCollectionResult> {
    const errors: string[] = [];
    let listing: ReturnType<typeof readCareersList<SkJob>>;
    try {
      const data = await fetchList();
      if (!data?.success)
        throw new Error("SK Careers list returned success=false");
      listing = readCareersList(data.list, data.totalCount);
    } catch (error) {
      return failedCareersList("sk-careers", error);
    }
    const { rows: jobs, listComplete } = listing;
    let skippedCount = 0;
    let failedCount = 0;
    const postings: Posting[] = [];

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

    return {
      postings,
      diagnostics: {
        source: "sk-careers",
        status: failedCount > 0 ? "partial" : "ok",
        listComplete,
        // 원본 목록 건수는 message 의 raw 가 갖는다. 계약상 이 값은 넘긴 공고 수다.
        collectedCount: postings.length,
        skippedCount,
        failedCount,
        discoveryModes: ["official-listing", "official-detail"],
        message: `sk-careers diagnostics: raw=${jobs.length}, accepted=${postings.length}, skipped=${skippedCount}, failed=${failedCount}`,
      },
      errors,
    };
  },
};
