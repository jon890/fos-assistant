import { memoryRequest } from "@/lib/memory-api";
import type { ProvenanceMark } from "@/lib/memory-provenance";

export type TaskKnowledgeItem = {
  id: number;
  title: string;
  content: string;
  revision: number;
  lastUsedOn: string | null;
  conversationId: string | null;
  provenance: ProvenanceMark[];
  shared?: boolean;
};

export type TaskKnowledgeGroup = {
  site: string | null;
  title: string;
  items: TaskKnowledgeItem[];
};

export type TaskKnowledgeRevision = {
  revision: number;
  content: string;
  changedAt: string;
  changedBy?: string | null;
};

export function readTaskKnowledgeRevisions(id: number) {
  return memoryRequest<TaskKnowledgeRevision[]>(
    `/api/task-knowledge/${id}/revisions`,
    "이력을 읽지 못했어요.",
  );
}

export function updateTaskKnowledge(
  id: number,
  revision: number,
  content: string,
) {
  return memoryRequest<TaskKnowledgeItem>(
    `/api/task-knowledge/${id}`,
    "요령을 고치지 못했어요.",
    { method: "PATCH", body: { expectedRevision: revision, content } },
  );
}

export function deleteTaskKnowledge(id: number) {
  return memoryRequest<null>(
    `/api/task-knowledge/${id}`,
    "요령을 지우지 못했어요.",
    { method: "DELETE" },
  );
}

export function proposeTaskKnowledge(id: number) {
  return memoryRequest<null>(
    `/api/task-knowledge/${id}/propose`,
    "공용 제안을 올리지 못했어요.",
    { method: "POST" },
  );
}
