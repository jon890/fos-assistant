import type { components } from "@fos/shared/contracts/control-plane";

export type PlaybookSite = components["schemas"]["AdminPlaybookSite"];

export type PlaybookRevision = components["schemas"]["AdminPlaybookRevision"];

export type PlaybookFile = components["schemas"]["AdminPlaybookFile"];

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

/** 확인 창이 보인 모든 파일의 버전을 보낸다. 그사이 하나라도 바뀌었으면 서버가 지우지 않는다. */
export function deletePlaybook(
  site: string,
  expectedRevisions: Record<string, number>,
) {
  return playbookRequest<null>(
    `${ROOT}/${encodeURIComponent(site)}/delete`,
    "작업 지식을 삭제하지 못했어요.",
    {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ expectedRevisions }),
    },
  );
}
