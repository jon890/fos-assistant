import { memoryRequest } from "@/lib/memory-api";

/**
 * 답을 만든 실행이 `memory_read` 로 본문을 읽은 기억 한 줄이다. `ChatDtos.MemoryUseView` 를 그대로 받는다.
 * 요약 구역처럼 조립이 넣은 기억은 오지 않는다.
 */
export type MemoryUse = {
  executionId: number;
  memoryId: number;
  title: string;
  scope: "USER" | "GROUP";
  /** 그 기억을 읽은 `memory_read` 호출의 도구 호출 id 다. 작업 과정의 그 줄을 찾는다. 옛 기록이면 비어 있다 */
  toolCallIds?: string[];
};

const READ_FAILED = "참고한 기억을 읽지 못했어요.";

/** 그 대화에서 고른 실행(최대 100개)의 답이 참고한 기억을 읽는다. 그 대화 답 줄의 실행이 아닌 번호는 서버가 뺀다. */
export const readMemoryUses = (
  conversationId: string,
  executionIds: number[],
) =>
  memoryRequest<MemoryUse[]>(
    `/api/chat/conversations/${conversationId}/memory-uses?executionIds=${executionIds.join(",")}`,
    READ_FAILED,
  );

/** 「기억을 떠올렸어요」 줄의 기억 단추다. `IRRELEVANT` 는 「관련 없음」, `WRONG` 은 「틀림」 이다. 기억 내용은 바뀌지 않는다. */
export type MemoryUseReaction = "IRRELEVANT" | "WRONG";

const REACT_FAILED = "반응을 남기지 못했어요. 잠시 뒤 다시 눌러 주세요.";

/** 답 하나가 참고한 기억 하나에 반응을 남긴다. 성공하면 본문 없이 끝난다. */
export const reactToMemoryUse = (
  conversationId: string,
  use: Pick<MemoryUse, "executionId" | "memoryId">,
  reaction: MemoryUseReaction,
) =>
  memoryRequest<null>(
    `/api/chat/conversations/${conversationId}/memory-uses/reactions`,
    REACT_FAILED,
    {
      method: "POST",
      body: { executionId: use.executionId, memoryId: use.memoryId, reaction },
    },
  );
