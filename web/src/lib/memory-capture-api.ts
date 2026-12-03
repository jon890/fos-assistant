import { memoryRequest, type MemoryApiResult } from "@/lib/memory-api";

/**
 * 에이전트가 대화에서 남긴 기억 기록 한 줄이다. `ChatDtos.MemoryCaptureView` 를 그대로 받는다.
 *
 * <p>`status` 는 항목의 지금 승인 상태다. 제안(`PROPOSED`)을 받아들이면 `kind` 는 그대로 두고 `ACCEPTED` 가 된다.
 */
export type MemoryCapture = {
  id: number;
  memoryId: number;
  executionId: number;
  answerExecutionId?: number | null;
  kind: "CREATED" | "UPDATED" | "PROPOSED" | "ARCHIVED";
  status: "ACCEPTED" | "PROPOSED" | "REJECTED";
  title: string;
  content: string;
  alwaysInject: boolean;
  /** 이 기록을 남긴 대화가 그 전에 바깥 글을 읽었다. 제안 카드가 그 사실을 보인다. */
  externalRead?: boolean;
  createdAt: string;
  /** 합치기에서 대신한(제안이면 받아들일 때 대신할) 옛 기억 가운데 지금 볼 수 있는 것의 제목이다. 합치기가 아니면 비어 있다. */
  replacedTitles?: string[];
  /** 개인 지식 문서의 기록이다. 문서는 `/memory` 의 문서 편집이 고치므로 카드에 고치기를 두지 않는다. */
  document?: boolean;
  documentKey?: string | null;
  /** 그 항목이 보관(제안이면 보관 제안)이다. */
  archive?: boolean;
};


const READ_FAILED = "기억 기록을 읽지 못했어요.";
const ACT_FAILED = "처리하지 못했어요. 잠시 뒤 다시 시도해 주세요.";
const UNDO_CONFLICT =
  "그 뒤에 바뀌어 되돌릴 수 없어요. 기억 화면에서 고쳐 주세요.";

export const readMemoryCaptures = (conversationId: string) =>
  memoryRequest<MemoryCapture[]>(
    `/api/chat/conversations/${conversationId}/memory-captures`,
    READ_FAILED,
  );

/** 되돌린다. 그 뒤에 바뀐 항목은 되돌릴 수 없다는 안내를 준다. */
export async function undoMemoryCapture(
  id: number,
): Promise<MemoryApiResult<null>> {
  const result = await memoryRequest<null>(
    `/api/memory-captures/${id}/undo`,
    ACT_FAILED,
    { method: "POST" },
  );
  return !result.ok && result.code === "MEMORY_REVISION_CONFLICT"
    ? { ...result, message: UNDO_CONFLICT }
    : result;
}

export const editMemory = (
  memoryId: number,
  input: { content: string; alwaysInject: boolean },
) =>
  memoryRequest<unknown>(`/api/memories/${memoryId}`, ACT_FAILED, {
    method: "PATCH",
    body: input,
  });

export const decideMemory = (memoryId: number, action: "accept" | "reject") =>
  memoryRequest<unknown>(`/api/memories/${memoryId}/${action}`, ACT_FAILED, {
    method: "POST",
  });
