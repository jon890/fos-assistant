import { callConnectorApi } from "@/lib/connector-action";
import type {
  Handoff,
  HandoffCloseResult,
  HandoffOutcome,
} from "@/lib/handoff";
import type { TaskCards } from "@/lib/task-card";

/** 그 대화의 열린 화면 넘기기를 읽는다. */
export const readHandoffs = (conversationId: string) =>
  callConnectorApi<Handoff[]>(
    `/api/chat/conversations/${conversationId}/handoffs`,
  );

/** 넘기기 카드 하나를 닫는다. 답이 단추의 글을 보낼지 정한다(`handoffCloseSends`). */
export const closeHandoff = (
  conversationId: string,
  handoffId: string,
  outcome: HandoffOutcome,
) =>
  callConnectorApi<{ result: HandoffCloseResult }>(
    `/api/chat/conversations/${conversationId}/handoffs/${handoffId}/close`,
    { method: "POST", body: { outcome } },
  );

/** 그 대화의 맡긴 일 카드를 읽는다. */
export const readTasks = (conversationId: string) =>
  callConnectorApi<TaskCards>(
    `/api/chat/conversations/${conversationId}/tasks`,
  );
