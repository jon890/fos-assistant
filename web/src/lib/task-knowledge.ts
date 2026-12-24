import type { components } from "@/lib/contracts/generated/control-plane";
import { memoryRequest } from "@/lib/memory-api";

type S = components["schemas"];

/** 개인 요령 하나다. 칸의 뜻은 계약의 `TaskKnowledgeItem` 이 갖는다 */
export type TaskKnowledgeItem = S["TaskKnowledgeItem"];
export type TaskKnowledgeGroup = S["TaskKnowledgeGroup"];
export type TaskKnowledgeRevision = S["TaskKnowledgeRevision"];
export type TaskKnowledgeOverlay = S["TaskKnowledgeOverlay"];
export type TaskKnowledgeOverlayLine = S["TaskKnowledgeOverlayLine"];
export type TaskKnowledgeOwnProposal = S["TaskKnowledgeOwnProposal"];

type PersonalCleanupReason = S["PersonalTaskKnowledgeCleanupReason"];

const CLEANUP_LABELS: Record<PersonalCleanupReason, string> = {
  STALE: "오래 쓰지 않음",
  FAILED: "실패가 이어짐",
  UNPLACED: "붙일 절이 없음",
};

export const OVERLAY_KIND_LABELS: Record<
  S["TaskKnowledgeOverlayKind"],
  string
> = { USUAL_OPTION: "늘 쓰는 옵션", DO_NOT: "하지 않기" };

export const OVERLAY_MODE_LABELS: Record<
  S["TaskKnowledgeOverlayMode"],
  string
> = { ADD: "덧붙임", REPLACE: "대신함" };

export function personalCleanupText(reasons: readonly PersonalCleanupReason[]) {
  return reasons.map((reason) => CLEANUP_LABELS[reason]).join(" · ");
}

export function readTaskKnowledgeRevisions(id: number) {
  return memoryRequest<TaskKnowledgeRevision[]>(
    `/api/task-knowledge/${id}/revisions`,
    "이력을 읽지 못했어요.",
  );
}

/** 주제 요령은 본문을, overlay 는 그 절의 줄 전체를 보낸다 */
export type TaskKnowledgeEdit =
  | { content: string }
  | { lines: readonly TaskKnowledgeOverlayLine[] };

export function updateTaskKnowledge(
  id: number,
  revision: number,
  edit: TaskKnowledgeEdit,
) {
  return memoryRequest<TaskKnowledgeItem>(
    `/api/task-knowledge/${id}`,
    "요령을 고치지 못했어요.",
    { method: "PATCH", body: { expectedRevision: revision, ...edit } },
  );
}

export function deleteTaskKnowledge(id: number) {
  return memoryRequest<null>(
    `/api/task-knowledge/${id}`,
    "요령을 지우지 못했어요.",
    { method: "DELETE" },
  );
}

export function withdrawTaskKnowledgeProposal(id: number) {
  return memoryRequest<null>(
    `/api/task-knowledge/proposals/${id}`,
    "제안을 거두지 못했어요.",
    { method: "DELETE" },
  );
}

export type TaskKnowledgeReviewAction = S["TaskKnowledgeReviewAction"];

export function reviewTaskKnowledge(
  id: number,
  expectedRevision: number,
  action: TaskKnowledgeReviewAction,
) {
  return memoryRequest<null>(
    `/api/task-knowledge/${id}/review`,
    "요령을 정리하지 못했어요.",
    { method: "POST", body: { expectedRevision, action } },
  );
}
