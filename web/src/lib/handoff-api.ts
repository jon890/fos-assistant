import { callConnectorApi } from "@/lib/connector-action";
import type {
  Handoff,
  HandoffCloseResult,
  HandoffOutcome,
} from "@/lib/handoff";
import type { AskAnswer } from "@/lib/delegated-ask";
import type { TaskCard, TaskCards, TaskStop } from "@/lib/task-card";
import type { StartPlanBody } from "@/lib/work-plan";
import type { SubtaskResult } from "@/lib/work-card";
import type { SubtaskSteps } from "@/lib/work-report";

/** 그 대화의 닫힌 로그인과 열린 화면 넘기기를 읽는다. */
export const readHandoffs = (conversationId: string) =>
  callConnectorApi<Handoff[]>(
    `/api/chat/conversations/${conversationId}/handoffs`,
    { method: "GET", headers: { "X-Include-Login-Results": "true" } },
  );

/** 넘기기 카드 하나를 닫는다. 이어 가는 일은 서버가 한다. */
export const closeHandoff = (
  conversationId: string,
  handoffId: string,
  outcome: HandoffOutcome,
) =>
  callConnectorApi<{ result: HandoffCloseResult }>(
    `/api/chat/conversations/${conversationId}/handoffs/${handoffId}/close`,
    { method: "POST", body: { outcome } },
  );

/** 시간이 지나 닫힌 로그인 카드를 다시 열어 멈춘 일을 이어 간다. 여러 번 보내도 한 번만 이어 간다. */
export const reopenLogin = (conversationId: string, handoffId: string) =>
  callConnectorApi<null>(
    `/api/chat/conversations/${conversationId}/handoffs/${handoffId}/login/reopen`,
    { method: "POST" },
  );

/**
 * 넘겨받은 화면을 펼치거나 접었다고 알린다. 결제 넘기기를 펼치면 서버가 결제 화면이 만료됐는지 판단한다. 판단 결과는 넘기기 변경 사건으로 온다
 * (`docs/features/connectors/payment-handoff/design.md` 의 「화면 판단(REQ1)」).
 */
export const viewHandoff = (
  conversationId: string,
  handoffId: string,
  state: "OPENED" | "FOLDED",
) =>
  callConnectorApi<null>(
    `/api/chat/conversations/${conversationId}/handoffs/${handoffId}/view`,
    { method: "POST", body: { state } },
  );

/** 그 대화의 맡긴 일 카드를 읽는다. */
export const readTasks = (conversationId: string) =>
  callConnectorApi<TaskCards>(
    `/api/chat/conversations/${conversationId}/tasks`,
  );

/** 맡긴 일 카드 하나를 그만둔다. 답은 `TaskStop` 이다(`docs/features/chat/single-chat-ui/design.md` 의 「그만두기(PR4)」). */
export const stopTask = (conversationId: string, taskId: number) =>
  callConnectorApi<TaskStop>(
    `/api/chat/conversations/${conversationId}/tasks/${taskId}/stop`,
    { method: "POST" },
  );

/** 일 카드 하나를 그만둔다. 일의 남은 하위 작업을 모두 그만두고 답은 `TaskStop` 이다(`docs/features/agent/multi-task-card/design.md` 의 「그만두기」). */
export const stopWork = (conversationId: string, workId: number) =>
  callConnectorApi<TaskStop>(
    `/api/chat/conversations/${conversationId}/works/${workId}/stop`,
    { method: "POST" },
  );

/** 큰 작업 카드의 줄 하나와 그 뒤에 이어지는 줄을 그만둔다. 답은 `TaskStop` 이고 카드는 그만둔 뒤의 그 일 카드다. */
export const stopSubtask = (
  conversationId: string,
  workId: number,
  subtaskId: number,
) =>
  callConnectorApi<TaskStop>(
    `/api/chat/conversations/${conversationId}/works/${workId}/subtasks/${subtaskId}/stop`,
    { method: "POST" },
  );

/** 큰 작업 카드 줄 하나의 결과 글을 읽는다. 결과가 아직 없으면 글이 null 이다. */
export const readSubtaskResult = (
  conversationId: string,
  workId: number,
  subtaskId: number,
) =>
  callConnectorApi<SubtaskResult>(
    `/api/chat/conversations/${conversationId}/works/${workId}/subtasks/${subtaskId}/result`,
  );

/** 일 카드 안의 질문 카드에 답한다. 답은 물은 실행으로 가고 대화에 메시지를 남기지 않는다(`docs/features/agent/delegated-ask/design.md` 의 「답하기」). */
export const answerDelegatedAsk = (
  conversationId: string,
  workId: number,
  askId: number,
  answers: string[][],
  selectedOptionIndexes: number[][],
) =>
  callConnectorApi<AskAnswer>(
    `/api/chat/conversations/${conversationId}/works/${workId}/asks/${askId}/answer`,
    {
      method: "POST",
      body: selectedOptionIndexes.some((row) => row.length)
        ? { answers, selectedOptionIndexes }
        : { answers },
    },
  );

/**
 * 큰 작업 카드 줄 하나의 작업 과정(마친 도구 호출)을 읽는다. 「작업 과정 보기」 를 처음 펼칠 때 부른다. `last` 를 주면 마지막 그 줄만 읽는다.
 * 진행 중 카드의 최근 세 줄이 쓴다
 */
export const readSubtaskSteps = (
  conversationId: string,
  workId: number,
  subtaskId: number,
  last?: number,
) =>
  callConnectorApi<SubtaskSteps>(
    `/api/chat/conversations/${conversationId}/works/${workId}/subtasks/${subtaskId}/steps${last === undefined ? "" : `?last=${last}`}`,
  );

/** 계획 카드의 시작 단추(「조건 보내기」, 「진행하기」)다. 답은 바뀐 일 카드다(`docs/features/agent/plan-preview/design.md` 의 「시작하기」). */
export const startWorkPlan = (
  conversationId: string,
  workId: number,
  body: StartPlanBody,
) =>
  callConnectorApi<TaskCard>(
    `/api/chat/conversations/${conversationId}/works/${workId}/start`,
    { method: "POST", body },
  );
