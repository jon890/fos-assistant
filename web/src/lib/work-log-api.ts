import type { ContractData } from "@/lib/control-plane-contract";
import type { components } from "@/lib/contracts/generated/control-plane";
export const WORK_LOG_KINDS = {
  WRITE: "쓰기",
  SEND: "보내기",
  BROWSER: "화면 조작",
  SHELL: "셸",
  SECRET: "비밀값 꺼내기",
} as const;

export type WorkLogAgent = components["schemas"]["AgentOption"];

export type WorkLogEntry = components["schemas"]["Entry"];

export type WorkLogPage = components["schemas"]["WorkLogPage"];

export type WorkLogRaw = ContractData<"/api/v1/work-log/{publicId}/raw", "get">;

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
