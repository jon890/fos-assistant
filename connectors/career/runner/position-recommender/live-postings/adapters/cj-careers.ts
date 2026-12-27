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
  isContractRole,
  isNonTargetTitle,
  isTargetRole,
  norm,
} from "../policy.ts";
import { readPageText, readPostingSections } from "../posting-sections.ts";

const UA = "Mozilla/5.0 (fos-assistant position recommender)";
const HOST = "https://recruit.cj.net";
const LIST_URL = `${HOST}/recruit/ko/recruit/recruit/searchNewGonggoList.fo`;
const TARGET_COMPANY_CODES = ["E10", "F97", "J10"];
const PAGE_SIZE = 120;
const MAX_PAGES = 20;

interface CjListResponse {
  ErrorCode?: number;
  ds_newRecruitList?: CjJob[];
}

interface CjJob {
  tot_cnt?: number | string;
  zz_jo_num?: string;
  gubun?: string;
  compnm?: string;
  company?: string;
  zz_title?: string;
  many_lng_zz_title?: string;
  job_cd_nm?: string;
  location_cd_nm?: string;
  zz_str_dt_str?: string;
  zz_end_dt_str?: string | null;
  zz_till_hire?: string;
  zz_close_yn?: string;
  zz_open_yn?: string;
  zz_target_1?: string;
  dday?: number | string;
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
      Referer: `${HOST}/recruit/ko/recruit/recruit/list.fo`,
      ...(init?.headers ?? {}),
    },
    signal: AbortSignal.timeout(20_000),
  });
  return { ok: r.ok, status: r.status, text: await r.text() };
}

async function fetchList(page: number): Promise<CjListResponse> {
  const body = new URLSearchParams({
    pageVal: String(page),
    pageIndex: String(PAGE_SIZE),
    orderDesc: "1",
    sch_title: "",
    arrGubun: "B",
    arrRecBu: "",
    arrRecJob: "",
    arrRecArea: "",
    schArea: "N",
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
  return JSON.parse(res.text) as CjListResponse;
}

async function readCjList() {
  const jobs = new Map<string, CjJob>();
  let expectedTotal: number | undefined;
  for (let page = 1; page <= MAX_PAGES; page++) {
    const data = await fetchList(page);
    if (data?.ErrorCode !== 0)
      throw new Error(`CJ Recruit ErrorCode=${data?.ErrorCode}`);
    const rows = data.ds_newRecruitList;
    if (!Array.isArray(rows)) throw new Error("목록 응답의 꼴이 다르다");
    // 전체 건수는 공고 행에만 있어 빈 배열만으로는 정상 0건인지 알 수 없다.
    if (rows.length === 0) throw new Error("목록이 비어 있다");
    for (const job of rows) {
      const id = norm(job?.zz_jo_num);
      const count = job?.tot_cnt;
      const total =
        typeof count === "string" && /^\d+$/.test(count)
          ? Number(count)
          : count;
      if (
        !id ||
        !normalizeTitle(job) ||
        !norm(job.company) ||
        !norm(job.zz_open_yn) ||
        !norm(job.zz_close_yn) ||
        typeof total !== "number" ||
        !Number.isSafeInteger(total) ||
        total < 1
      ) {
        throw new Error("목록 공고의 꼴이 다르다");
      }
      expectedTotal ??= total;
      if (total !== expectedTotal)
        throw new Error("공고마다 전체 건수가 다르다");
      if (jobs.has(id)) throw new Error("목록에 같은 공고가 다시 나왔다");
      jobs.set(id, job);
    }
    if (jobs.size === expectedTotal)
      return { jobs: [...jobs.values()], listComplete: true };
    if (
      expectedTotal === undefined ||
      rows.length < PAGE_SIZE ||
      jobs.size > expectedTotal
    )
      throw new Error("읽은 공고 수와 전체 건수가 다르다");
  }
  return { jobs: [...jobs.values()], listComplete: false };
}

async function fetchDetailHtml(jobId: string): Promise<string> {
  const res = await fetchText(
    `${HOST}/recruit/ko/recruit/recruit/detail.fo?zz_jo_num=${encodeURIComponent(jobId)}`,
  );
  if (!res.ok) throw new Error(`HTTP ${res.status}`);
  if (!res.text.trim()) throw new Error("본문이 없다");
  return res.text;
}

function normalizeTitle(job: CjJob): string {
  return cleanDetail(job.many_lng_zz_title || job.zz_title || "", 180).replace(
    /<BR>/gi,
    " ",
  );
}

function skillsFromText(text: string): string[] {
  const skills = [
    "Java",
    "Kotlin",
    "Spring",
    "Backend",
    "Server",
    "Cloud",
    "AWS",
    "Kubernetes",
    "AI",
    "Data",
    "Platform",
    "MySQL",
  ];
  const low = text.toLowerCase();
  return skills
    .filter((skill) => low.includes(skill.toLowerCase()))
    .slice(0, 12);
}

/** 목록의 값만으로 대상 공고를 고른다. 상세 페이지의 글은 `detailHtml` 에서만 담고, 못 읽었으면 비워 둔다. */
export function parseCjPosting(job: CjJob, detailHtml: string): Posting | null {
  const id = norm(job.zz_jo_num);
  const title = normalizeTitle(job);
  const company = cleanDetail(job.compnm, 120);
  if (!id || !title || !company) return null;
  if (!TARGET_COMPANY_CODES.includes(norm(job.company))) return null;
  if (job.zz_open_yn !== "Y" || job.zz_close_yn === "Y") return null;
  if (String(job.dday ?? "") === "00000") return null;

  const roleText = `${company} ${title} ${job.job_cd_nm ?? ""} ${job.location_cd_nm ?? ""}`;
  if (isContractRole(title)) return null;
  if (isNonTargetTitle(title)) return null;
  if (
    !isTargetRole(roleText) &&
    !hasKeyword(roleText, ["백엔드개발", "backend engineer"])
  )
    return null;

  const fullText = `${company} ${title} ${job.job_cd_nm ?? ""} ${job.location_cd_nm ?? ""} ${readPageText(detailHtml)}`;
  const due = job.zz_till_hire === "Y" ? "" : norm(job.zz_end_dt_str);
  return {
    source: "cj-careers",
    discoveryMode: "official-listing",
    company,
    title,
    url: `${HOST}/recruit/ko/recruit/recruit/detail.fo?zz_jo_num=${encodeURIComponent(id)}`,
    identityHash: `cj-careers:${id}`,
    linkType: "direct_posting",
    postingStatus: "open",
    activeEvidence: `CJ Recruit official searchNewGonggoList returned zz_jo_num=${id}`,
    openedAt: norm(job.zz_str_dt_str),
    ...closeWindow(due),
    category: norm(job.job_cd_nm),
    summary: `${norm(job.location_cd_nm)} / ${company}`,
    tags: classify(fullText),
    skills: skillsFromText(fullText),
    dueTime: due,
    ...readPostingSections(detailHtml, title),
  };
}

export const cjCareersAdapter: SourceAdapter = {
  id: "cj-careers",
  name: "cj-careers",
  async collect(): Promise<AdapterCollectionResult> {
    const errors: string[] = [];
    let rawCount = 0;
    let skippedCount = 0;
    let failedCount = 0;
    let listComplete = false;
    let listingFailed = false;
    const postings: Posting[] = [];

    try {
      const listing = await readCjList();
      const { jobs } = listing;
      listComplete = listing.listComplete;
      rawCount = jobs.length;
      for (const job of jobs) {
        try {
          if (!parseCjPosting(job, "")) {
            skippedCount++;
            continue;
          }
          let detailHtml = "";
          try {
            detailHtml = await fetchDetailHtml(norm(job.zz_jo_num));
          } catch (error) {
            failedCount++;
            errors.push(`cj-careers detail ${job.zz_jo_num ?? ""}: ${error}`);
          }
          const posting = parseCjPosting(job, detailHtml);
          if (!posting) continue;
          if (detailHtml && !posting.mainTasks && !posting.requirements) {
            failedCount++;
            errors.push(
              `cj-careers detail ${job.zz_jo_num ?? ""}: 업무와 자격을 찾지 못했다`,
            );
          }
          postings.push(posting);
        } catch (error) {
          failedCount++;
          errors.push(`cj-careers parse ${job.zz_jo_num ?? ""}: ${error}`);
        }
      }
    } catch (error) {
      listingFailed = true;
      failedCount++;
      errors.push(`cj-careers list failed: ${error}`);
    }

    return {
      postings,
      diagnostics: {
        source: "cj-careers",
        status: listingFailed ? "failed" : failedCount > 0 ? "partial" : "ok",
        listComplete,
        // 원본 목록 건수는 message 의 raw 가 갖는다. 계약상 이 값은 넘긴 공고 수다.
        collectedCount: postings.length,
        skippedCount,
        failedCount,
        discoveryModes: ["official-listing", "official-detail"],
        message: listingFailed
          ? errors[0]
          : `cj-careers diagnostics: target_companies=${TARGET_COMPANY_CODES.join(",")}, raw=${rawCount}, accepted=${postings.length}, skipped=${skippedCount}, failed=${failedCount}, complete=${listComplete}`,
      },
      errors,
    };
  },
};
