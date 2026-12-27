import { fetchWithRetry } from "../../../../../core/runtime/retry.ts";
import type {
  AdapterCollectionResult,
  DiscoveryMode,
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
// Wanted의 개발 전체 직군이다. 백엔드와 AI Platform 후보는 후속 역할 경계에서 선별한다.
const WANTED_DEVELOPMENT_JOB_GROUP_ID = 518;
// limit 이 20 을 넘으면 HTTP 200 에 빈 data 를 준다. 50 이상에서 확인했다.
const WANTED_PAGE_SIZE = 20;
// 상세를 이 횟수만큼 연속으로 실패하면 남은 공고를 부르지 않는다.
const WANTED_DETAIL_FAILURE_LIMIT = 5;

function wantedIdentity(id: unknown): string | null {
  if (typeof id !== "number" || !Number.isInteger(id) || id <= 0) return null;
  return `wanted:${id}`;
}

function isWantedActive(job: Record<string, unknown>): boolean {
  return wantedRecruitment(job) === "active";
}

function wantedRecruitment(
  job: Record<string, unknown>,
): "active" | "ended" | "unknown" {
  const status = norm(job.status ?? "").toLowerCase();
  if (status === "active") return "active";
  // 2026-12-28 에 오래된 공고 상세에서 확인한 종료 값은 close 이다.
  if (status === "close") return "ended";
  return "unknown";
}

class WantedDetailRequestError extends Error {
  readonly httpStatus: number;

  constructor(pid: number, httpStatus: number) {
    super(`wanted detail ${pid}: HTTP ${httpStatus}`);
    this.name = "WantedDetailRequestError";
    this.httpStatus = httpStatus;
  }
}

async function wantedDetail(pid: number): Promise<Record<string, unknown>> {
  const r = await fetchWithRetry(
    `https://www.wanted.co.kr/api/v4/jobs/${pid}`,
    {
      method: "GET",
      headers: { "User-Agent": UA },
      timeoutMs: 20_000,
    },
  );
  if (!r.ok) throw new WantedDetailRequestError(pid, r.status);
  const data = (await r.json()) as Record<string, unknown>;
  return (data.job as Record<string, unknown>) ?? {};
}

export type WantedRecheckVerdicts = {
  active: number[];
  ended: number[];
  unknown: number[];
  notFound: number[];
  failed: number[];
  unchecked: number[];
};

/**
 * 저장된 공고의 상세를 다시 본다. 429 재시도와 다섯 번 연속 실패는 목록 수집과 같다.
 * 404 는 마감이 아니고, 요청이 이어서 실패한 것도 아니라 뒤 공고를 계속 본다.
 */
export async function recheckWantedDetails(
  pids: number[],
): Promise<WantedRecheckVerdicts> {
  const active: number[] = [];
  const ended: number[] = [];
  const unknown: number[] = [];
  const notFound: number[] = [];
  const failed: number[] = [];
  let streak = 0;
  for (let index = 0; index < pids.length; index++) {
    const pid = pids[index]!;
    try {
      const detail = await wantedDetail(pid);
      streak = 0;
      if (Object.keys(detail).length === 0) {
        unknown.push(pid);
        continue;
      }
      const recruitment = wantedRecruitment(detail);
      if (recruitment === "ended") ended.push(pid);
      else if (recruitment === "active") active.push(pid);
      else unknown.push(pid);
    } catch (error) {
      if (
        error instanceof WantedDetailRequestError &&
        error.httpStatus === 404
      ) {
        notFound.push(pid);
        streak = 0;
        continue;
      }
      failed.push(pid);
      streak++;
      if (streak >= WANTED_DETAIL_FAILURE_LIMIT) {
        return {
          active,
          ended,
          unknown,
          notFound,
          failed,
          unchecked: pids.slice(index + 1),
        };
      }
    }
  }
  return { active, ended, unknown, notFound, failed, unchecked: [] };
}

export function postingFromWantedDetail(
  pid: number,
  detail: Record<string, unknown>,
  discoveryMode: DiscoveryMode,
  targetRoleOnly: boolean,
  fallback?: {
    company?: string;
    title?: string;
    category?: string;
    summary?: string;
  },
): Posting | null {
  if (!isWantedActive(detail)) return null;

  const d = (
    typeof detail.detail === "object" && detail.detail !== null
      ? detail.detail
      : {}
  ) as Record<string, unknown>;
  const companyDetail = (
    typeof detail.company === "object" && detail.company !== null
      ? detail.company
      : {}
  ) as Record<string, unknown>;
  const company = norm(companyDetail.name ?? fallback?.company);
  const title = norm(detail.position ?? fallback?.title);
  const detailText = (
    ["intro", "main_tasks", "requirements", "preferred_points"] as const
  )
    .map((k) => norm(d[k]))
    .join(" ");
  const employeeTypeTags = (detail.employee_type_tags as unknown[]) ?? [];
  const employeeType = employeeTypeTags
    .filter(
      (t): t is Record<string, unknown> => typeof t === "object" && t !== null,
    )
    .map((t) => norm(t.title ?? t.name ?? t.commonName))
    .join(" ");
  const fullText = `${company} ${title} ${fallback?.category ?? ""} ${employeeType} ${detailText}`;

  if (!company || !title) return null;
  if (isIneligibleEmployment(title, employeeType)) return null;
  if (targetRoleOnly && isNonTargetTitle(title)) return null;
  if (targetRoleOnly && !isTargetRole(fullText)) return null;
  const identityHash = wantedIdentity(pid);
  if (identityHash === null) return null;

  const skillTags = (detail.skill_tags as unknown[]) ?? [];
  const skills = skillTags
    .map((tag) => {
      if (typeof tag === "object" && tag !== null) {
        const t = tag as Record<string, unknown>;
        return norm(t.title ?? t.name);
      }
      return norm(tag);
    })
    .filter(Boolean)
    .slice(0, 12);

  const categoryTags = (detail.category_tags as unknown[]) ?? [];
  const category =
    categoryTags
      .filter(
        (t): t is Record<string, unknown> =>
          typeof t === "object" && t !== null,
      )
      .map((t) => norm(t.title))
      .filter(Boolean)
      .join(", ") ||
    fallback?.category ||
    "";

  return {
    source: "wanted",
    discoveryMode,
    company,
    title,
    employmentType: employeeType || undefined,
    url: `https://www.wanted.co.kr/wd/${pid}`,
    identityHash,
    linkType: "direct_posting",
    postingStatus: "active",
    activeEvidence: `Wanted API detail status=active (${discoveryMode})`,
    openedAt: "",
    ...closeWindow(detail.due_time),
    category,
    summary: fallback?.summary ?? "",
    tags: classify(fullText),
    skills,
    dueTime: norm(detail.due_time),
    mainTasks: [d.intro, d.main_tasks]
      .map((text) => cleanDetail(text))
      .filter(Boolean)
      .join(" "),
    requirements: cleanDetail(d.requirements),
    preferred: cleanDetail(d.preferred_points),
  };
}

interface WantedCollection {
  postings: Posting[];
  /** 상세 요청이나 파싱이 실패해 판단하지 못한 공고 수. */
  failedCount: number;
  skippedCount: number;
  /** 목록에서 중복을 빼고 읽은 수. 직무 필터 전이다. */
  listedCount: number;
  /** 첫 쪽이 비었거나 첫 요청이 실패했다. 개발 직군 목록이 0건이면 API 가 달라진 것이다. */
  listBroken: boolean;
  /** 상세가 연속으로 실패해 멈추고 보지 않은 공고 수. */
  uncheckedCount: number;
  /** 상세 상태가 close 인 공고 식별자. 저장 단계가 이 공고만 내린다. */
  endedIdentityHashes: string[];
  /** 목록에서 읽은 공고 식별자. 직무를 건너뛰거나 상세를 멈추기 전에 본 것도 포함한다. */
  listedIdentityHashes: string[];
  /** 목록의 마지막 쪽까지 읽었고, 상세도 중간에 멈추지 않았다. */
  listComplete: boolean;
  errors: string[];
}

interface WantedListPage {
  items: Record<string, unknown>[];
  hasNext: boolean;
}

interface WantedPageRead {
  items: Record<string, unknown>[];
  listedCount: number;
  failedCount: number;
  listBroken: boolean;
  listComplete: boolean;
  errors: string[];
}

function wantedListUrl(
  jobGroupId: number,
  limit: number,
  offset: number,
): string {
  const params = new URLSearchParams({
    job_group_id: String(jobGroupId),
    country: "kr",
    job_sort: "job.latest_order",
    locations: "all",
    limit: String(limit),
    offset: String(offset),
  });
  return `https://www.wanted.co.kr/api/chaos/navigation/v1/results?${params}`;
}

function isWantedRow(item: unknown): item is Record<string, unknown> {
  if (typeof item !== "object" || item === null) return false;
  return typeof (item as { id?: unknown }).id === "number";
}

function wantedHasNext(body: unknown): boolean {
  if (typeof body !== "object" || body === null) return false;
  const links = (body as { links?: unknown }).links;
  if (typeof links !== "object" || links === null) return false;
  const next = (links as { next?: unknown }).next;
  return typeof next === "string" && next.length > 0;
}

async function readWantedListPage(url: string): Promise<WantedListPage> {
  const response = await fetch(url, {
    headers: { "User-Agent": UA },
    signal: AbortSignal.timeout(20_000),
  });
  if (!response.ok) throw new Error(`HTTP ${response.status}`);
  const body = (await response.json()) as { data?: unknown };
  if (!Array.isArray(body.data)) throw new Error("data 가 배열이 아니다");
  return {
    items: body.data as Record<string, unknown>[],
    hasNext: wantedHasNext(body),
  };
}

/**
 * 20건씩 offset 을 늘려 `wantedLimit` 건까지 읽는다.
 * `links.next` 는 다음 쪽이 있다는 표시만 쓰고, 그 주소는 부르지 않는다.
 */
async function readWantedPages(
  jobGroupId: number,
  wantedLimit: number,
): Promise<WantedPageRead> {
  const items: Record<string, unknown>[] = [];
  const seen = new Set<number>();
  const errors: string[] = [];
  if (wantedLimit <= 0) {
    return {
      items,
      listedCount: 0,
      failedCount: 0,
      listBroken: false,
      listComplete: false,
      errors,
    };
  }

  // 겹친 공고로 한 쪽이 줄어들면 그다음 쪽을 한 번 더 읽는다.
  const maxPages = Math.ceil(wantedLimit / WANTED_PAGE_SIZE) + 1;
  let offset = 0;
  // 다음이 없다는 쪽을 보기 전에 상한이나 쪽 수에서 멈추면 목록의 끝이 아니다.
  let listEnded = false;
  for (
    let pageNumber = 0;
    pageNumber < maxPages && items.length < wantedLimit;
    pageNumber++
  ) {
    const limit = Math.min(WANTED_PAGE_SIZE, wantedLimit - items.length);
    let page: WantedListPage;
    try {
      page = await readWantedListPage(wantedListUrl(jobGroupId, limit, offset));
    } catch (error) {
      errors.push(`wanted navigation offset=${offset}: ${error}`);
      return {
        items,
        listedCount: items.length,
        failedCount: 1,
        listBroken: pageNumber === 0,
        listComplete: false,
        errors,
      };
    }
    if (page.items.length === 0) {
      if (pageNumber === 0) {
        errors.push("wanted list: 첫 쪽이 0건이다");
        return {
          items,
          listedCount: 0,
          failedCount: 1,
          listBroken: true,
          listComplete: false,
          errors,
        };
      }
      // 앞 쪽이 다음을 알려 이 쪽을 불렀다. 빈 응답은 목록의 끝이 아니다.
      errors.push(`wanted list: offset=${offset} 쪽이 0건이다`);
      return {
        items,
        listedCount: items.length,
        failedCount: 1,
        listBroken: false,
        listComplete: false,
        errors,
      };
    }
    if (!page.items.every(isWantedRow)) {
      errors.push(`wanted list: offset=${offset} 쪽의 공고 형식이 아니다`);
      return {
        items,
        listedCount: items.length,
        failedCount: 1,
        listBroken: pageNumber === 0,
        listComplete: false,
        errors,
      };
    }
    for (const item of page.items) {
      if (items.length >= wantedLimit) break;
      const id = item.id;
      if (typeof id === "number") {
        if (seen.has(id)) continue;
        seen.add(id);
      }
      items.push(item);
    }
    if (!page.hasNext) {
      listEnded = true;
      break;
    }
    offset += page.items.length;
  }
  if (!listEnded) {
    // 상한에서 멈춘 것은 실패가 아니다. 끝까지 읽지 않았음만 남긴다.
    return {
      items,
      listedCount: items.length,
      failedCount: 0,
      listBroken: false,
      listComplete: false,
      errors,
    };
  }
  return {
    items,
    listedCount: items.length,
    failedCount: 0,
    listBroken: false,
    listComplete: true,
    errors,
  };
}

async function fetchWanted(
  jobGroupId: number,
  limit = 120,
  targetRoleOnly = true,
  includeDetail = true,
): Promise<WantedCollection> {
  const read = await readWantedPages(jobGroupId, limit);
  const out: Posting[] = [];
  const errors = [...read.errors];
  const listedIdentityHashes = read.items.flatMap((item) => {
    const identity = wantedIdentity(item.id);
    return identity ? [identity] : [];
  });
  const endedIdentityHashes: string[] = [];
  let failedCount = read.failedCount;
  let skippedCount = 0;
  let uncheckedCount = 0;
  let listComplete = read.listComplete;
  let detailFailures = 0;
  for (let index = 0; index < read.items.length; index++) {
    const item = read.items[index]!;
    const companyObj = (item.company ?? {}) as Record<string, unknown>;
    const catTagObj = (item.category_tag ?? {}) as Record<string, unknown>;
    const company = norm(companyObj.name);
    const title = norm(item.position);
    const categoryText = norm(catTagObj.text);
    const text = `${company} ${title} ${categoryText}`;
    if (targetRoleOnly && isNonTargetTitle(`${title} ${categoryText}`)) {
      skippedCount++;
      continue;
    }
    if (targetRoleOnly && !isTargetRole(text)) {
      skippedCount++;
      continue;
    }
    const pid = item.id as number;
    let detail: Record<string, unknown> = {};
    if (includeDetail && pid) {
      try {
        detail = await wantedDetail(pid);
        detailFailures = 0;
      } catch (error) {
        // 이 실패를 세지 않으면 상세 API 가 전부 죽은 날도 오류 0건으로 보고된다.
        // wanted 는 후보를 가장 많이 넣는 소스라 그 실행이 정상으로 읽힌다.
        failedCount++;
        errors.push(`wanted detail ${pid}: ${error}`);
        detailFailures++;
        if (detailFailures >= WANTED_DETAIL_FAILURE_LIMIT) {
          uncheckedCount = read.items.length - index - 1;
          listComplete = false;
          if (uncheckedCount > 0) {
            errors.push(
              `wanted detail: 연속 실패 이후 확인하지 않은 공고 ${uncheckedCount}건`,
            );
          }
          break;
        }
        continue;
      }
    }
    if (includeDetail && Object.keys(detail).length === 0) {
      // 본문이 없으면 모집 여부를 판단하지 못한다. 직무가 달라 건너뛴 것과 구분한다.
      failedCount++;
      errors.push(`wanted detail ${pid}: 상세가 비어 있다`);
      continue;
    }
    if (includeDetail && wantedRecruitment(detail) === "unknown") {
      failedCount++;
      errors.push(`wanted detail ${pid}: 모집 상태를 알 수 없다`);
      continue;
    }
    if (includeDetail && wantedRecruitment(detail) === "ended") {
      const identity = wantedIdentity(pid);
      if (identity) endedIdentityHashes.push(identity);
    }

    const addressObj = (item.address ?? {}) as Record<string, unknown>;
    const posting = postingFromWantedDetail(
      pid,
      detail,
      "broad",
      targetRoleOnly,
      {
        company,
        title,
        category: categoryText,
        summary: norm(addressObj.location),
      },
    );
    if (posting) out.push(posting);
    else skippedCount++;
  }
  return {
    postings: out,
    failedCount,
    skippedCount,
    listedCount: read.listedCount,
    listBroken: read.listBroken,
    uncheckedCount,
    listComplete,
    endedIdentityHashes,
    listedIdentityHashes,
    errors,
  };
}

export const wantedAdapter: SourceAdapter = {
  id: "wanted",
  name: "wanted",
  async collect({
    targetRoleOnly,
    wantedLimit,
  }): Promise<AdapterCollectionResult> {
    const {
      postings,
      failedCount,
      skippedCount,
      listedCount,
      listBroken,
      uncheckedCount,
      listComplete,
      endedIdentityHashes,
      listedIdentityHashes,
      errors,
    } = await fetchWanted(
      WANTED_DEVELOPMENT_JOB_GROUP_ID,
      wantedLimit,
      targetRoleOnly,
      true,
    );
    return {
      postings,
      diagnostics: {
        source: "wanted",
        status: listBroken ? "failed" : failedCount > 0 ? "partial" : "ok",
        collectedCount: postings.length,
        skippedCount,
        failedCount,
        discoveryModes: ["broad"],
        listComplete,
        ...(endedIdentityHashes.length > 0 ? { endedIdentityHashes } : {}),
        message: `wanted diagnostics: listed=${listedCount}, broad=${postings.length}, failed=${failedCount}, unchecked=${uncheckedCount}, complete=${listComplete}`,
      },
      wantedListedIdentityHashes: listedIdentityHashes,
      errors,
    };
  },
};
