import type { CleanupReason } from "@fos/shared/lib/task-knowledge-cleanup.ts";

export type PlaybookSite = {
  site: string;
  title: string;
  // 사이트가 아닌 브라우저 공통 요령이면 참이고 목록 맨 앞에 온다.
  common?: boolean;
  paths: string[];
  cleanupCandidates?: {
    path: string;
    reasons: CleanupReason[];
    // 브라우저 공통 요령과 같은 채 남은 줄이다. 저장하거나 그대로 두면 빈다.
    overlapLines?: string[];
  }[];
};

export type PlaybookRevision = {
  revision: number;
  content: string;
  changedAt: string;
  changedBy: string | null;
  // 배포가 원문을 바꾼 줄이면 참이다. 이때 changedBy 는 null 이다.
  deployed?: boolean;
};

export type PlaybookFile = {
  id: number;
  path: string;
  revision: number;
  content: string;
  lastUsedOn: string | null;
  revisions: PlaybookRevision[];
};

export type ReadResult<T> =
  | { ok: true; data: T }
  | { ok: false; message: string; current?: PlaybookFile };

const ROOT = "/api/admin/task-knowledge/playbooks";

export async function playbookRequest<T>(
  url: string,
  fallback: string,
  init?: RequestInit,
): Promise<ReadResult<T>> {
  try {
    const response = await fetch(url, init);
    if (response.ok) {
      const body = await response.text();
      return { ok: true, data: (body ? JSON.parse(body) : null) as T };
    }
    const error = (await response.json()) as {
      message?: string;
      current?: PlaybookFile;
    };
    return {
      ok: false,
      message: [400, 409].includes(response.status)
        ? (error.message ?? fallback)
        : fallback,
      ...(response.status === 409 && error.current
        ? { current: error.current }
        : {}),
    };
  } catch {
    return { ok: false, message: fallback };
  }
}

export function readPlaybookSites(signal?: AbortSignal) {
  return playbookRequest<PlaybookSite[]>(
    ROOT,
    "사이트 목록을 불러오지 못했어요.",
    {
      signal,
    },
  );
}

function fileUrl(site: string, path: string) {
  return `${ROOT}/${encodeURIComponent(site)}?${new URLSearchParams({ path })}`;
}

export function readPlaybookFile(
  site: string,
  path: string,
  signal?: AbortSignal,
) {
  return playbookRequest<PlaybookFile>(
    fileUrl(site, path),
    "파일을 불러오지 못했어요.",
    {
      signal,
    },
  );
}

export function changePlaybook(
  site: string,
  path: string,
  expectedRevision: number,
  change: { content: string } | { restoreRevision: number },
) {
  const restore = "restoreRevision" in change;
  return playbookRequest<PlaybookFile>(
    fileUrl(site, path),
    restore ? "이전 원문으로 되돌리지 못했어요." : "파일을 저장하지 못했어요.",
    {
      method: restore ? "POST" : "PATCH",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ expectedRevision, ...change }),
    },
  );
}

export function keepPlaybook(
  site: string,
  path: string,
  expectedRevision: number,
) {
  const query = new URLSearchParams({ path });
  return playbookRequest<null>(
    `${ROOT}/${encodeURIComponent(site)}/review?${query}`,
    "그대로 두기를 저장하지 못했어요.",
    {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ expectedRevision }),
    },
  );
}
