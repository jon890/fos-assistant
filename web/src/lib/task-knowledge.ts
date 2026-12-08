import type { components } from "@/lib/contracts/generated/control-plane";
import { memoryRequest } from "@/lib/memory-api";

type S = components["schemas"];

/** 개인 요령 하나다. 칸의 뜻은 계약의 `TaskKnowledgeItem` 이 갖는다 */
export type TaskKnowledgeItem = S["TaskKnowledgeItem"];
export type TaskKnowledgeGroup = S["TaskKnowledgeGroup"];
export type TaskKnowledgeRevision = S["TaskKnowledgeRevision"];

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

export type TaskKnowledgeReview =
  | { action: "KEEP" | "ARCHIVE" }
  | {
      action: "MERGE";
      targetId: number;
      targetRevision: number;
      content: string;
    };

export function reviewTaskKnowledge(
  id: number,
  expectedRevision: number,
  review: TaskKnowledgeReview,
) {
  return memoryRequest<null>(
    `/api/task-knowledge/${id}/review`,
    "요령을 정리하지 못했어요.",
    { method: "POST", body: { expectedRevision, ...review } },
  );
}
