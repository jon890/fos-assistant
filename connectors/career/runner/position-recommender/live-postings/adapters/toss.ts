import {
  missingCareerEvidence,
  readCareersList,
  stripCareerHtml,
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
  isIneligibleEmployment,
  isTargetPostingRole,
  isTargetRole,
  isTargetRoleTitle,
  norm,
} from "../policy.ts";

const UA = "Mozilla/5.0 (fos-assistant position recommender)";

const TOSS_HOST = "https://toss.im";
const TOSS_JOB_DETAIL_URL = `${TOSS_HOST}/career/job-detail?job_id=`;
const TOSS_POSTS_API =
  "https://api-public.toss.im/api-public/v3/ipd-thor/api/v1/workspaces/13/posts";
const TOSS_JOB_GROUPS_API =
  "https://api-public.toss.im/api/v3/ipd-eggnog/career/job-groups";
const TOSS_FEED_URLS = [
  "https://toss.im/career/jobs",
  "https://toss.im/career",
];
// 2026-12-28(KST) 기사 API를 읽어 20쪽에서 다음 쪽이 없음을 확인했다.
const TOSS_MAX_POST_PAGES = 40;
const TOSS_MAX_ARTICLES = 25;
// 2026-12-28(KST) 기사와 채용 페이지에서 찾은 64건 중 공식 목록과 겹치지 않은 공고는 47건이었다.
const TOSS_MAX_JOB_DETAILS = 80;

const TOSS_APPLY_EVIDENCE_KEYS = [
  "applyType",
  "apply_type",
  "applyUrl",
  "apply_url",
  "applyLink",
  "apply_link",
  "requisitionId",
  "requisition_id",
  "applicationForm",
  "application_form",
  "greenhouseId",
  "ashbyId",
  "applyButton",
];
const TOSS_TITLE_KEYS = [
  "title",
  "jobTitle",
  "positionName",
  "position",
  "name",
  "subject",
];
const TOSS_CONTENT_KEYS = [
  "description",
  "jobDescription",
  "content",
  "body",
  "detail",
  "responsibilities",
  "mainTasks",
  "main_tasks",
  "requirements",
  "qualifications",
  "preferred",
  "preferredPoints",
  "preferred_points",
  "recommended",
];
const TOSS_EMPLOYMENT_KEYS = [
  "employmentType",
  "employment_type",
  "jobType",
  "job_type",
  "contractType",
  "contract_type",
  "employeeType",
  "employee_type",
  "workType",
  "hireType",
];
const TOSS_DEADLINE_KEYS = [
  "dueDate",
  "due_date",
  "deadline",
  "closingDate",
  "closing_date",
  "closesAt",
  "closes_at",
  "endDate",
  "end_date",
  "applicationDeadline",
  "dueTime",
  "due_time",
];
const TOSS_DEPARTMENT_KEYS = [
  "department",
  "team",
  "organization",
  "group",
  "jobCategory",
];

type TossMetadata = {
  id?: number;
  name?: string;
  value?: unknown;
};

type TossJob = {
  id?: number;
  title?: string;
  content?: string;
  company_name?: string;
  first_published?: string;
  updated_at?: string;
  application_deadline?: string | null;
  location?: { name?: string };
  metadata?: TossMetadata[];
};

type TossJobGroup = {
  id?: number;
  title?: string;
  primary_job?: TossJob;
  jobs?: TossJob[];
};

interface TossFetchResult {
  ok: boolean;
  status: number;
  text: string;
}

export function tossDetailRejectReason(
  status: number,
): "closed_or_removed" | "http" {
  return status === 404 || status === 410 ? "closed_or_removed" : "http";
}

async function tossFetch(url: string): Promise<TossFetchResult> {
  const r = await fetch(url, {
    headers: {
      "User-Agent": UA,
      "Accept-Language": "ko-KR,ko;q=0.9",
      Origin: TOSS_HOST,
      Referer: "https://toss.im/career/jobs",
    },
    signal: AbortSignal.timeout(20_000),
  });
  const text = r.ok ? await r.text() : "";
  return { ok: r.ok, status: r.status, text };
}

async function tossJson(url: string): Promise<unknown> {
  const res = await tossFetch(url);
  if (!res.ok) throw new Error(`HTTP ${res.status}`);
  return JSON.parse(res.text) as unknown;
}

function extractNextData(html: string): unknown {
  const m = html.match(/<script id="__NEXT_DATA__"[^>]*>([\s\S]*?)<\/script>/);
  if (!m) return null;
  try {
    return JSON.parse(m[1]);
  } catch {
    return null;
  }
}

/** Distinct job_id values reachable from job-detail CTA links in this HTML/JSON text. */
function extractJobDetailIds(text: string): string[] {
  const ids = new Set<string>();
  const re = /job-detail\?job_id=([0-9A-Za-z._~-]+)/g;
  let m: RegExpExecArray | null;
  while ((m = re.exec(text)) !== null) ids.add(m[1]);
  return [...ids];
}

async function collectTossPostApiJobIds() {
  const ids = new Set<string>();
  let articleCount = 0;
  let listComplete = false;
  let error: string | undefined;
  for (let page = 1; page <= TOSS_MAX_POST_PAGES; page++) {
    try {
      const data = (await tossJson(`${TOSS_POSTS_API}?page=${page}`)) as {
        success?: { results?: unknown[]; next?: string | null };
      } | null;
      const results = data?.success?.results;
      if (!Array.isArray(results)) throw new Error("목록 응답의 꼴이 다르다");
      articleCount += results.length;
      for (const raw of results) {
        for (const id of extractJobDetailIds(JSON.stringify(raw))) ids.add(id);
      }
      if (!data?.success?.next) {
        listComplete = true;
        break;
      }
    } catch (cause) {
      error = `토스 기사 목록 ${page}쪽: ${cause}`;
      break;
    }
  }
  return { articleCount, ids, listComplete, error };
}

/** Career-article (non job-detail) links under /career, used only to find more CTAs. */
function extractTossArticleUrls(html: string): string[] {
  const urls = new Set<string>();
  const re = /\/career\/(?:article|story|stories|blog|news)[^"'\s)]*/g;
  let m: RegExpExecArray | null;
  while ((m = re.exec(html)) !== null) {
    const path = m[0].replace(/&amp;/g, "&");
    urls.add(path.startsWith("http") ? path : TOSS_HOST + path);
  }
  return [...urls];
}

/** Depth-first scan for the first non-empty string/number value under any of `keys`. */
function deepFindString(node: unknown, keys: string[]): string {
  const wanted = new Set(keys.map((k) => k.toLowerCase()));
  const stack: unknown[] = [node];
  while (stack.length > 0) {
    const cur = stack.pop();
    if (Array.isArray(cur)) {
      for (const v of cur) stack.push(v);
    } else if (cur && typeof cur === "object") {
      for (const [k, v] of Object.entries(cur as Record<string, unknown>)) {
        if (
          wanted.has(k.toLowerCase()) &&
          (typeof v === "string" || typeof v === "number")
        ) {
          const s = cleanDetail(v, 2000);
          if (s) return s;
        }
        stack.push(v);
      }
    }
  }
  return "";
}

/** Collect up to `limit` string/number values under any of `keys` (for JD assembly). */
function deepCollectStrings(
  node: unknown,
  keys: string[],
  limit = 6,
): string[] {
  const wanted = new Set(keys.map((k) => k.toLowerCase()));
  const out: string[] = [];
  const stack: unknown[] = [node];
  while (stack.length > 0 && out.length < limit) {
    const cur = stack.pop();
    if (Array.isArray(cur)) {
      for (const v of cur) stack.push(v);
    } else if (cur && typeof cur === "object") {
      for (const [k, v] of Object.entries(cur as Record<string, unknown>)) {
        if (
          wanted.has(k.toLowerCase()) &&
          (typeof v === "string" || typeof v === "number")
        ) {
          const s = cleanDetail(v, 600);
          if (s) out.push(s);
        }
        stack.push(v);
      }
    }
  }
  return out;
}

/** True if any of `keys` exists with a meaningful (non-empty) value anywhere in the tree. */
function deepHasKey(node: unknown, keys: string[]): boolean {
  const wanted = new Set(keys.map((k) => k.toLowerCase()));
  const stack: unknown[] = [node];
  while (stack.length > 0) {
    const cur = stack.pop();
    if (Array.isArray(cur)) {
      for (const v of cur) stack.push(v);
    } else if (cur && typeof cur === "object") {
      for (const [k, v] of Object.entries(cur as Record<string, unknown>)) {
        if (wanted.has(k.toLowerCase())) {
          if (
            v !== null &&
            v !== "" &&
            v !== false &&
            !(Array.isArray(v) && v.length === 0)
          )
            return true;
        }
        stack.push(v);
      }
    }
  }
  return false;
}

function parseNestedJsonStrings(node: unknown, limit = 30): unknown[] {
  const out: unknown[] = [];
  const stack: unknown[] = [node];
  while (stack.length > 0 && out.length < limit) {
    const cur = stack.pop();
    if (typeof cur === "string") {
      const value = cur.trim();
      if (
        value.startsWith("{") &&
        (value.includes('"applyType"') ||
          value.includes('"requisitionId"') ||
          value.includes('"description"'))
      ) {
        try {
          out.push(JSON.parse(value));
        } catch {
          // Ignore non-JSON strings; the outer Next payload remains available.
        }
      }
    } else if (Array.isArray(cur)) {
      for (const v of cur) stack.push(v);
    } else if (cur && typeof cur === "object") {
      for (const v of Object.values(cur as Record<string, unknown>))
        stack.push(v);
    }
  }
  return out;
}

function tossRoots(data: unknown): unknown[] {
  return data ? [data, ...parseNestedJsonStrings(data)] : [];
}

function deepFindStringAny(roots: unknown[], keys: string[]): string {
  for (const root of roots) {
    const found = deepFindString(root, keys);
    if (found) return found;
  }
  return "";
}

function deepCollectStringsAny(
  roots: unknown[],
  keys: string[],
  limit = 6,
): string[] {
  const out: string[] = [];
  for (const root of roots) {
    out.push(...deepCollectStrings(root, keys, limit - out.length));
    if (out.length >= limit) break;
  }
  return out;
}

function deepHasKeyAny(roots: unknown[], keys: string[]): boolean {
  return roots.some((root) => deepHasKey(root, keys));
}

function htmlMeta(html: string, prop: string): string {
  const re = new RegExp(
    `<meta[^>]+(?:property|name)=["']${prop}["'][^>]*content=["']([^"']+)["']`,
    "i",
  );
  const m = html.match(re);
  return m ? cleanDetail(m[1]) : "";
}

function htmlTitle(html: string): string {
  const og = htmlMeta(html, "og:title");
  if (og) return og;
  const m = html.match(/<title[^>]*>([\s\S]*?)<\/title>/i);
  return m
    ? cleanDetail(m[1])
        .replace(/\s*[|\-–]\s*토스.*$/, "")
        .trim()
    : "";
}

function tossMetadata(job: TossJob, needles: string[]): string {
  for (const item of job.metadata ?? []) {
    const name = norm(item.name);
    if (!name) continue;
    if (!needles.some((needle) => name.includes(needle))) continue;
    const value = item.value;
    if (Array.isArray(value)) return value.map(norm).filter(Boolean).join(", ");
    return cleanDetail(value, 4000);
  }
  return "";
}

function tossJobDescription(job: TossJob): string {
  return (
    tossMetadata(job, ["Job Description"]) || cleanDetail(job.content, 4000)
  );
}

function tossCategory(job: TossJob): string {
  return tossMetadata(job, ["Job Category"]);
}

function tossCompany(job: TossJob): string {
  return (
    tossMetadata(job, ["소속 자회사"]) ||
    tossMetadata(job, ["공통 채용"]) ||
    norm(job.company_name) ||
    "Toss"
  );
}

function tossEmployment(job: TossJob): string {
  return tossMetadata(job, ["Employment_Type", "고용_형태"]);
}

function tossSearchText(job: TossJob): string {
  return [
    tossMetadata(job, ["외부 노출용 키워드", "Keywords"]),
    tossMetadata(job, ["검색에 쓰일 키워드", "SearchKeywords"]),
  ]
    .filter(Boolean)
    .join(" ");
}

function tossHiddenForList(job: TossJob): boolean {
  return /true|yes/i.test(tossMetadata(job, ["미노출", "ShouldHiddenForList"]));
}

function tossRoleSpecificityReject(
  company: string,
  title: string,
): string | null {
  const normalizedCompany = norm(company).toLowerCase();
  const normalizedTitle = norm(title);

  const isTossRootCompany =
    normalizedCompany === "토스" || normalizedCompany === "toss";
  const isGenericServerDeveloper =
    /^server developer(?:\s*\([^)]+\)|\s*\[[^\]]+\].*)?$/i.test(
      normalizedTitle,
    );
  if (isTossRootCompany && isGenericServerDeveloper) {
    return "generic_toss_server_chapter";
  }

  return null;
}

/**
 * Parse Korean/English section headings from a Toss JD content blob.
 * Toss API returns the full JD as one "Job Description" text blob; this splits it into
 * mainTasks / requirements / preferred sections.
 */
function parseTossJDSections(content: string): {
  mainTasks: string;
  requirements: string;
  preferred: string;
} {
  const REQ_RE =
    /(?:지원\s*자격|지원자격|필수\s*요건|자격\s*요건|필요\s*역량|이런\s*분이\s*필요해요|이런\s*분을\s*찾습니다|이런\s*경험이\s*있다면|Requirements?|What\s+we\s+look\s+for|Qualifications?)/i;
  const PREF_RE =
    /(?:우대\s*사항|우대사항|선호\s*역량|이런\s*경험이\s*있으면\s*더|있으면\s*더\s*좋은|Preferred)/i;

  const reqM = REQ_RE.exec(content);
  const prefM = PREF_RE.exec(content);

  // heading start indexes (where the next section begins)
  const reqHeadStart = reqM ? reqM.index : content.length;
  const prefHeadStart = prefM ? prefM.index : content.length;

  // content start indexes (right after the heading)
  const reqContentStart = reqM ? reqM.index + reqM[0].length : -1;
  const prefContentStart = prefM ? prefM.index + prefM[0].length : -1;

  const slice = (from: number, to: number, limit: number): string =>
    from < 0 || to <= from ? "" : cleanDetail(content.slice(from, to), limit);

  return {
    mainTasks: slice(0, Math.min(reqHeadStart, prefHeadStart), 900),
    requirements:
      reqContentStart >= 0
        ? slice(reqContentStart, prefHeadStart, 900)
        : cleanDetail(content, 900),
    preferred:
      prefContentStart >= 0 ? slice(prefContentStart, content.length, 500) : "",
  };
}

export function postingFromTossApiJob(
  group: TossJobGroup,
  job: TossJob,
  targetRoleOnly: boolean,
): TossParse {
  const id = job.id ?? group.id;
  const title = norm(job.title ?? group.title);
  const content = tossJobDescription(job);
  if (tossHiddenForList(job)) return { reject: "api_hidden" };

  const employment = tossEmployment(job);
  const company = tossCompany(job);
  const category = tossCategory(job);
  const keywords = tossSearchText(job);
  const fullText = `${company} ${title} ${category} ${keywords} ${employment} ${content}`;

  if (isIneligibleEmployment(title, employment))
    return { reject: "contract_intern_freelance" };
  const specificityReject = tossRoleSpecificityReject(company, title);
  if (specificityReject) return { reject: specificityReject };
  if (!id || !title) {
    return {
      reject: missingCareerEvidence(content, title)
        ? "detail_unverified"
        : "api_no_content",
    };
  }
  const sections = parseTossJDSections(content);
  if (
    targetRoleOnly &&
    !isTargetRoleTitle(title) &&
    !isTargetPostingRole(title, sections.mainTasks)
  ) {
    return {
      reject: missingCareerEvidence(content, title)
        ? "detail_unverified"
        : "not_target_title",
    };
  }
  if (targetRoleOnly && !isTargetRole(fullText)) {
    return {
      reject: missingCareerEvidence(content, title)
        ? "detail_unverified"
        : "not_target_role",
    };
  }

  const due =
    job.application_deadline ||
    tossMetadata(job, ["클로징 일자", "ExpiryDate"]);
  return {
    posting: {
      source: "toss-careers",
      discoveryMode: "official-listing",
      company,
      title,
      employmentType: employment || undefined,
      url: `${TOSS_JOB_DETAIL_URL}${id}`,
      identityHash: `toss-careers:${id}`,
      linkType: "direct_posting",
      postingStatus: "open",
      activeEvidence:
        "개별 공고 open 확인 (Toss official job-groups API + individual job id)",
      openedAt: norm(job.first_published ?? job.updated_at),
      ...closeWindow(due),
      category,
      summary: norm(job.location?.name),
      tags: classify(fullText),
      skills: [],
      dueTime: norm(due),
      ...sections,
    },
  };
}

async function collectTossJobGroups(targetRoleOnly: boolean): Promise<{
  postings: Posting[];
  totalJobs: number;
  rejected: Record<string, number>;
}> {
  const rejected: Record<string, number> = {};
  const reject = (reason: string) => {
    rejected[reason] = (rejected[reason] ?? 0) + 1;
  };
  const data = (await tossJson(TOSS_JOB_GROUPS_API)) as {
    success?: TossJobGroup[];
  };
  const { rows: groups } = readCareersList(data?.success);
  const postings: Posting[] = [];
  let totalJobs = 0;

  for (const group of groups) {
    const jobs =
      group.jobs && group.jobs.length > 0
        ? group.jobs
        : group.primary_job
          ? [group.primary_job]
          : [];
    for (const job of jobs) {
      totalJobs++;
      const parsed = postingFromTossApiJob(group, job, targetRoleOnly);
      if (parsed.posting) postings.push(parsed.posting);
      else if (parsed.reject) reject(parsed.reject);
    }
  }

  if (totalJobs === 0) throw new Error("목록에 공고가 없다");
  return { postings, totalJobs, rejected };
}

interface TossParse {
  posting?: Posting;
  reject?: string;
}

function parseTossJobDetail(
  url: string,
  res: TossFetchResult,
  targetRoleOnly: boolean,
): TossParse {
  if (!res.ok) return { reject: tossDetailRejectReason(res.status) };
  const html = res.text;
  const data = extractNextData(html);
  const roots = tossRoots(data);

  let title = deepFindStringAny(roots, TOSS_TITLE_KEYS);
  if (!title) title = htmlTitle(html);

  let content = deepCollectStringsAny(roots, TOSS_CONTENT_KEYS).join(" ");
  if (!content) {
    content = cleanDetail(stripCareerHtml(html), 4000);
  }

  const applyEvidence =
    deepHasKeyAny(roots, TOSS_APPLY_EVIDENCE_KEYS) ||
    /지원\s*하기|apply\s*now|"applyType"|requisition|application-form|apply-button/i.test(
      html,
    );

  const employment = deepFindStringAny(roots, TOSS_EMPLOYMENT_KEYS);
  const company =
    deepFindStringAny(roots, ["companyName", "company"]) || "Toss";
  const fullText = `${title} ${content} ${employment}`;
  if (isIneligibleEmployment(title, employment))
    return { reject: "contract_intern_freelance" };
  const specificityReject = tossRoleSpecificityReject(company, title);
  if (specificityReject) return { reject: specificityReject };

  if (!title || !applyEvidence) {
    return {
      reject: missingCareerEvidence(content, title)
        ? "detail_unverified"
        : !title
          ? "no_content"
          : "no_apply_evidence",
    };
  }
  const sections = parseTossJDSections(content);
  const structuredTasks = deepFindStringAny(roots, [
    "responsibilities",
    "mainTasks",
    "main_tasks",
    "role",
  ]);
  const mainTasks = [
    ...new Set([sections.mainTasks, structuredTasks].filter(Boolean)),
  ].join(" ");
  if (
    targetRoleOnly &&
    !isTargetRoleTitle(title) &&
    !isTargetPostingRole(title, mainTasks)
  ) {
    return {
      reject: missingCareerEvidence(content, title)
        ? "detail_unverified"
        : "not_target_title",
    };
  }
  if (targetRoleOnly && !isTargetRole(fullText)) {
    return {
      reject: missingCareerEvidence(content, title)
        ? "detail_unverified"
        : "not_target_role",
    };
  }

  const department = deepFindStringAny(roots, TOSS_DEPARTMENT_KEYS);
  const dueRaw = deepFindStringAny(roots, TOSS_DEADLINE_KEYS);
  // Rolling / always-open postings carry no real deadline.
  const due = /상시|수시|always|rolling/i.test(dueRaw) ? "" : dueRaw;

  return {
    posting: {
      source: "toss-careers",
      discoveryMode: "official-detail",
      company,
      title,
      employmentType: employment || undefined,
      url,
      identityHash: `toss-careers:${url.match(/job_id=([^&]+)/)?.[1] ?? url}`,
      linkType: "direct_posting",
      postingStatus: "open",
      activeEvidence: "job-detail page + apply evidence",
      openedAt: "",
      ...closeWindow(due),
      category: department,
      summary: department,
      tags: classify(fullText),
      skills: [],
      dueTime: due,
      mainTasks,
      requirements:
        deepFindStringAny(roots, ["requirements", "qualifications"]) ||
        sections.requirements,
      preferred:
        deepFindStringAny(roots, [
          "preferred",
          "preferredPoints",
          "preferred_points",
        ]) || sections.preferred,
    },
  };
}

export const tossAdapter: SourceAdapter = {
  id: "toss-careers",
  name: "toss-careers",
  async collect({ targetRoleOnly }): Promise<AdapterCollectionResult> {
    const rejected: Record<string, number> = {};
    const reject = (r: string) => {
      rejected[r] = (rejected[r] ?? 0) + 1;
    };
    const articleUrls = new Set<string>();
    const jobIds = new Set<string>();
    const out: Posting[] = [];
    let apiAccepted = 0;
    let apiTotalJobs = 0;
    let listingError = "";

    // 0. Official listing API. This is the main Toss careers source; it exposes
    // grouped positions and sub-positions such as AI Engineer (Platform/Model/etc).
    try {
      const api = await collectTossJobGroups(targetRoleOnly);
      apiAccepted = api.postings.length;
      apiTotalJobs = api.totalJobs;
      out.push(...api.postings);
      for (const [reason, count] of Object.entries(api.rejected)) {
        rejected[reason] = (rejected[reason] ?? 0) + count;
      }
    } catch (error) {
      listingError = `토스 공식 공고 목록: ${error}`;
      reject("job_groups_api_http");
    }

    // 1. Discovery: the public article API exposes CTA job-detail URLs. The API
    // results themselves are still treated only as discovery articles.
    const postApi = await collectTossPostApiJobIds();
    for (const id of postApi.ids) jobIds.add(id);
    for (let i = 0; i < postApi.articleCount; i++)
      articleUrls.add(`api-public-post:${i + 1}`);
    if (postApi.error) reject("post_api_http");

    // 2. Discovery fallback: pull job-detail CTA ids + career-article links from the HTML feed.
    for (const feed of TOSS_FEED_URLS) {
      try {
        const res = await tossFetch(feed);
        if (!res.ok) {
          reject("feed_http");
          continue;
        }
        for (const id of extractJobDetailIds(res.text)) jobIds.add(id);
        for (const a of extractTossArticleUrls(res.text)) articleUrls.add(a);
      } catch {
        reject("feed_http");
      }
    }

    // 3. Follow a bounded set of career article pages to find more job-detail CTAs.
    const htmlArticleUrls = [...articleUrls].filter((a) =>
      a.startsWith("http"),
    );
    for (const a of htmlArticleUrls.slice(0, TOSS_MAX_ARTICLES)) {
      try {
        const res = await tossFetch(a);
        if (!res.ok) continue;
        for (const id of extractJobDetailIds(res.text)) jobIds.add(id);
      } catch {
        // Individual article fetch failures are non-fatal for discovery.
      }
    }

    // 공식 목록에서 공고로 만든 주소는 상세 조회 상한에 넣지 않는다.
    const listedUrls = new Set(out.map((posting) => posting.url));
    const detailUrls = [...jobIds]
      .map((id) => `${TOSS_JOB_DETAIL_URL}${id}`)
      .filter((url) => !listedUrls.has(url));
    for (const url of detailUrls.slice(0, TOSS_MAX_JOB_DETAILS)) {
      let res: TossFetchResult;
      try {
        res = await tossFetch(url);
      } catch {
        reject("http");
        continue;
      }
      const parsed = parseTossJobDetail(url, res, targetRoleOnly);
      if (parsed.posting) out.push(parsed.posting);
      else if (parsed.reject) reject(parsed.reject);
    }

    const rejectSummary =
      Object.entries(rejected)
        .map(([k, v]) => `${k}=${v}`)
        .join(", ") || "-";
    const unverifiedCount = rejected.detail_unverified ?? 0;
    const failedCount =
      (rejected.http ?? 0) +
      (rejected.post_api_http ?? 0) +
      (rejected.feed_http ?? 0) +
      (rejected.job_groups_api_http ?? 0) +
      unverifiedCount;
    const skippedCount =
      Object.values(rejected).reduce((sum, count) => sum + count, 0) -
      unverifiedCount;
    const errors = listingError ? [listingError] : [];
    if (postApi.error) errors.push(postApi.error);
    if (unverifiedCount > 0)
      errors.push(
        `토스: 읽을 본문이 없어 확인하지 못한 공고 ${unverifiedCount}건`,
      );
    const message =
      (listingError ? `${listingError}, ` : "") +
      `toss-careers diagnostics: job_groups_total=${apiTotalJobs}, job_groups_accepted=${apiAccepted}, ` +
      `article_candidates=${articleUrls.size}, article_api_complete=${postApi.listComplete}, html_article_candidates=${htmlArticleUrls.length}, ` +
      `discovered_job_ids=${jobIds.size}, job_detail_urls=${detailUrls.length}, accepted=${out.length}, rejected={${rejectSummary}}`;
    tossAdapter.note = message;
    return {
      postings: out,
      diagnostics: {
        source: "toss-careers",
        listComplete:
          !listingError &&
          postApi.listComplete &&
          htmlArticleUrls.length <= TOSS_MAX_ARTICLES &&
          detailUrls.length <= TOSS_MAX_JOB_DETAILS,
        status:
          listingError && out.length === 0
            ? "failed"
            : failedCount > 0
              ? "partial"
              : "ok",
        collectedCount: out.length,
        skippedCount,
        failedCount,
        discoveryModes: ["official-listing", "official-detail"],
        message,
      },
      errors,
    };
  },
};
