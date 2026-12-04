export const WORK_LOG_KINDS = {
  WRITE: "쓰기",
  SEND: "보내기",
  BROWSER: "화면 조작",
  SHELL: "셸",
  SECRET: "비밀값 꺼내기",
} as const;

export type WorkLogAgent = { id: number; name: string | null };

export type WorkLogEntry = {
  publicId: string;
  agentName: string | null;
  conversationPublicId: string | null;
  executionId: number | null;
  deletedConversation: boolean;
  kind: keyof typeof WORK_LOG_KINDS;
  target: string;
  summary: string;
  occurredAt: string;
  result: "DONE" | "FAILED" | "UNKNOWN" | null;
  rawErased: boolean;
  hasRaw: boolean;
};

export type WorkLogPage = {
  items: WorkLogEntry[];
  nextCursor: string | null;
  agents: WorkLogAgent[];
};

export type WorkLogRaw =
  { text: string } | { head: string; bytes: number; sha256: string };

export async function readWorkLogPage(
  { agentId, kind, cursor }: { agentId: string; kind: string; cursor?: string },
  signal?: AbortSignal,
): Promise<WorkLogPage> {
  const query = new URLSearchParams();
  if (agentId) query.set("agentId", agentId);
  if (kind) query.set("kind", kind);
  if (cursor) query.set("cursor", cursor);
  return read<WorkLogPage>(`/api/work-log?${query}`, signal);
}

export async function readWorkLogRaw(publicId: string): Promise<WorkLogRaw> {
  return read<WorkLogRaw>(`/api/work-log/${encodeURIComponent(publicId)}/raw`);
}

async function read<T>(url: string, signal?: AbortSignal): Promise<T> {
  const response = await fetch(url, { cache: "no-store", signal });
  if (!response.ok) throw new Error("작업 기록을 읽지 못했어요.");
  return response.json() as Promise<T>;
}
