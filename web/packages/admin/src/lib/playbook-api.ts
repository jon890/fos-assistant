export type PlaybookSite = {
  site: string;
  title: string;
  paths: string[];
};

export type PlaybookRevision = {
  revision: number;
  content: string;
  changedAt: string;
  changedBy: string | null;
};

export type PlaybookFile = {
  id: number;
  path: string;
  revision: number;
  content: string;
  lastUsedOn: string | null;
  revisions: PlaybookRevision[];
};

type ReadResult<T> =
  | { ok: true; data: T }
  | { ok: false; message: string; current?: PlaybookFile };

const ROOT = "/api/admin/task-knowledge/playbooks";

async function read<T>(
  url: string,
  fallback: string,
  init?: RequestInit,
): Promise<ReadResult<T>> {
  try {
    const response = await fetch(url, init);
    if (response.ok) return { ok: true, data: (await response.json()) as T };
    const error = (await response.json()) as {
      message?: string;
      current?: PlaybookFile;
    };
    return {
      ok: false,
      message: response.status === 400 ? (error.message ?? fallback) : fallback,
      ...(response.status === 409 && error.current
        ? { current: error.current }
        : {}),
    };
  } catch {
    return { ok: false, message: fallback };
  }
}

export function readPlaybookSites(signal?: AbortSignal) {
  return read<PlaybookSite[]>(ROOT, "사이트 목록을 불러오지 못했어요.", {
    signal,
  });
}

function fileUrl(site: string, path: string) {
  return `${ROOT}/${encodeURIComponent(site)}?${new URLSearchParams({ path })}`;
}

export function readPlaybookFile(
  site: string,
  path: string,
  signal?: AbortSignal,
) {
  return read<PlaybookFile>(fileUrl(site, path), "파일을 불러오지 못했어요.", {
    signal,
  });
}

export function changePlaybook(
  site: string,
  path: string,
  expectedRevision: number,
  change: { content: string } | { restoreRevision: number },
) {
  const restore = "restoreRevision" in change;
  return read<PlaybookFile>(
    fileUrl(site, path),
    restore ? "이전 원문으로 되돌리지 못했어요." : "파일을 저장하지 못했어요.",
    {
      method: restore ? "POST" : "PATCH",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ expectedRevision, ...change }),
    },
  );
}
