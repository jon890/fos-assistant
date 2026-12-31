import type { ChatEvent } from "@/lib/chat-event";
import type {
  ExecutionTreeNode,
  ExecutionTreeResponse,
} from "@/components/execution/execution-tree";
import { subagentLabel } from "../../../../packages/shared/src/lib/format.ts";
import { isIntentJudgeNode } from "../../../../packages/shared/src/lib/intent-judgment.ts";
import {
  toolLabel,
  type ConnectorToolName,
} from "../../../../packages/shared/src/lib/tool-label.ts";
import { interimKey } from "../turn-stream-text.ts";
import {
  applyDelegationActivity,
  BLOCKED_CODE,
  completedState,
} from "./activity-delegation.ts";

export type ActivityItemKind = "tool" | "subagent" | "interim";
export type ActivityItemState =
  | "running"
  | "done"
  | "failed"
  /** Control Plane 이 막아 실행하지 않은 도구다. 실패와 달리 시작하지도 않았다 */
  | "blocked"
  | "stopped"
  | "unfinished"
  | "result-missing"
  /** 답이 끝날 때 아직 도는 맡긴 실행이다. 결과는 다음 답으로 온다 */
  | "handed-off";

export type ActivityItem = {
  key: string;
  kind: ActivityItemKind;
  name: string;
  /** 플러그인 도구의 서비스 이름과 도구 제목. 그 밖의 항목은 null */
  connector: ConnectorToolName | null;
  /** 맡은 에이전트가 적은 조작의 목적이다. 있으면 도구 문구 대신 보인다 */
  purpose?: string;
  /** 줄 아래에 보일 검색어나 읽은 사이트 이름이다. 서버가 골라 가린 `shownDetail` 만 담고 명령 원문은 담지 않는다 */
  detail: string | null;
  /** `browser_turn_wait` 줄의 기다리는 까닭. 다른 작업이 붙잡았으면 `browser_held` 이고 그 대화의 링크가 붙는다 */
  detailKind?: string;
  /** `browser_held` 줄의 브라우저를 붙잡은 대화다. 열 수 없으면 null 이다 */
  detailConversationId?: string | null;
  detailConversationTitle?: string | null;
  model: string | null;
  inputTokens: number | null;
  outputTokens: number | null;
  durationMs: number | null;
  state: ActivityItemState;
  pairKey: string | null;
  /** 다른 에이전트에게 맡긴 실행의 도우미 줄과 그 도구 줄이다. 답이 끝나도 실패로 세지 않는다 */
  delegated?: boolean;
  /** 맡긴 실행의 도구 줄이면 그 도우미 줄의 `pairKey`(맡은 실행 번호)다 */
  parent?: string;
  /** `agent_delegate` 도구 줄의 맡은 에이전트 이름이다. Control Plane 이 보낸 맡김 줄이나 실행 트리에서 받는다 */
  delegatedAgentName?: string;
  /** 실행 트리에서만 받는 도구 호출 id(이름과 함께 병렬 줄 짝짓기, 기억 줄 연결)와 `tool_call` 이 실제로 부른 도구 이름(`shownToolName`)이다 */
  toolCallId?: string;
  calledToolName?: string;
};

export type ActivityState = {
  items: ActivityItem[];
  startedAt: number;
  endedAt: number | null;
  /** 로그인을 마치고 이어 가는 turn 이면 이어 간 답의 번호다. 답이 오기 전의 기다림 줄도 그 답에 붙여 그린다 */
  continuesMessageId?: number | null;
};

/** 항목이 화면에 보이는 문장이다. 적은 목적이 있으면 그것이고, 없으면 도구 문구다. 도구 문구는 그리는 때 정해 도는 중과 끝남의 말이 다르다. */
export function activityLabel(item: ActivityItem): string {
  if (item.purpose) return item.purpose;
  return item.kind === "tool"
    ? toolLabel(
        shownToolName(item),
        item.state === "running",
        item.connector,
        item.delegatedAgentName,
      )
    : item.name;
}

export function shownToolName(item: ActivityItem): string {
  return item.calledToolName ?? item.name;
}

export function emptyActivity(startedAt: number): ActivityState {
  return { items: [], startedAt, endedAt: null };
}

export function failActivity(
  state: ActivityState,
  endedAt: number,
): ActivityState {
  return {
    ...state,
    endedAt,
    items: state.items
      .filter((item) => item.kind !== "interim")
      .map((item) =>
        item.state === "running"
          ? {
              ...item,
              state: item.delegated
                ? "handed-off"
                : item.kind === "subagent"
                  ? "result-missing"
                  : "unfinished",
            }
          : item,
      ),
  };
}

function append(
  items: ActivityItem[],
  item: Omit<ActivityItem, "key">,
): ActivityItem[] {
  return [...items, { ...item, key: `${items.length}` }];
}

function finish(
  items: ActivityItem[],
  kind: ActivityItemKind,
  pairKey: string | null,
  event: ChatEvent,
): ActivityItem[] {
  const index = items.findIndex(
    (item) =>
      item.kind === kind &&
      item.state === "running" &&
      (kind === "subagent" && !pairKey ? true : item.pairKey === pairKey),
  );
  if (index < 0) {
    return append(items, {
      kind,
      name:
        kind === "tool"
          ? (event.toolName ?? "도구")
          : subagentLabel(null, event.goal ?? event.detail),
      connector: kind === "tool" ? (event.connector ?? null) : null,
      detail: kind === "tool" ? (event.shownDetail ?? null) : null,
      model: event.model ?? null,
      inputTokens: event.inputTokens ?? null,
      outputTokens: event.outputTokens ?? null,
      durationMs: event.durationMs ?? null,
      state: completedState(event),
      pairKey,
      delegatedAgentName: event.delegatedAgentName ?? undefined,
      toolCallId: event.toolCallId ?? undefined,
      calledToolName: event.calledToolName ?? undefined,
      detailKind: event.detailKind ?? undefined,
      detailConversationId: event.detailConversationId ?? undefined,
      detailConversationTitle:
        event.detailKind === "browser_held" && event.detailConversationId
          ? (event.detailConversationTitle ?? null)
          : undefined,
    });
  }
  return items.map((item, position) =>
    position === index
      ? {
          ...item,
          connector: item.connector ?? event.connector ?? null,
          delegatedAgentName:
            item.delegatedAgentName ?? event.delegatedAgentName ?? undefined,
          calledToolName:
            event.calledToolName ?? item.calledToolName ?? undefined,
          // 끝 사건의 빈 `shownDetail` 은 시작 사건의 대상(검색어)을 지우지 않는다.
          detail:
            kind === "tool" ? event.shownDetail || item.detail : item.detail,
          detailKind: event.detailKind ?? item.detailKind,
          detailConversationId: event.detailKind
            ? (event.detailConversationId ?? null)
            : item.detailConversationId,
          detailConversationTitle: event.detailKind
            ? event.detailKind === "browser_held" && event.detailConversationId
              ? (event.detailConversationTitle ?? null)
              : null
            : item.detailConversationTitle,
          model: event.model ?? item.model,
          inputTokens: event.inputTokens ?? item.inputTokens,
          outputTokens: event.outputTokens ?? item.outputTokens,
          durationMs: event.durationMs ?? item.durationMs,
          state: completedState(event),
        }
      : item,
  );
}

export function applyChatEvent(
  state: ActivityState,
  event: ChatEvent,
): ActivityState {
  if (event.type === "reset") return { ...state, items: [] };
  if (event.type === "done") return failActivity(state, Date.now());
  if (event.type === "stopped")
    return {
      ...state,
      endedAt: Date.now(),
      items: state.items
        .filter((item) => item.kind !== "interim")
        .map((item) =>
          item.state === "running" ? { ...item, state: "stopped" } : item,
        ),
    };
  const items = state.items;
  if (
    event.type === "interim" &&
    event.text?.trim() &&
    state.endedAt === null
  ) {
    const pairKey = interimKey(event);
    if (
      items.some((item) => item.kind === "interim" && item.pairKey === pairKey)
    )
      return state;
    return {
      ...state,
      items: append(items, {
        kind: "interim",
        name: event.text,
        connector: null,
        detail: null,
        model: null,
        inputTokens: null,
        outputTokens: null,
        durationMs: null,
        state: "done",
        pairKey,
      }),
    };
  }
  if (event.type === "tool") {
    const name = event.toolName ?? "도구";
    const pairKey = `${name}#${event.toolCallId ?? ""}`;
    if (event.phase === "completed")
      return { ...state, items: finish(items, "tool", pairKey, event) };
    if (event.phase === "started")
      return {
        ...state,
        items: append(items, {
          kind: "tool",
          name,
          connector: event.connector ?? null,
          detail: event.shownDetail ?? null,
          model: null,
          inputTokens: null,
          outputTokens: null,
          durationMs: null,
          state: "running",
          pairKey,
          delegatedAgentName: event.delegatedAgentName ?? undefined,
          toolCallId: event.toolCallId ?? undefined,
        }),
      };
  }
  if (event.type === "subagent") {
    if (event.phase === "started")
      return {
        ...state,
        items: append(items, {
          kind: "subagent",
          name: subagentLabel(null, event.goal ?? event.detail),
          connector: null,
          detail: null,
          model: event.model ?? null,
          inputTokens: null,
          outputTokens: null,
          durationMs: null,
          state: "running",
          pairKey: event.subagentId ?? null,
        }),
      };
    if (event.phase === "completed")
      return {
        ...state,
        items: finish(items, "subagent", event.subagentId ?? null, event),
      };
  }
  // 모델이 바뀐 사건(`switched`)은 대화의 작업 과정에 줄을 만들지 않는다. 관리자 영역의 실행 상세만 보인다.
  return state;
}

/**
 * 실행 트리를 작업 과정 항목으로 바꾼다.
 *
 * <p>끝난 답에서 완료 사건이 없는 자식은 결과를 받지 못한 것으로 보인다. 사용자가 중지한 답만
 * 「중지됨」 으로 보이고, 다른 창에서 도는 turn 은 `running` 을 주어 그대로 둔다.
 */
export function fromTree(
  tree: ExecutionTreeResponse,
  options: { running?: boolean; cancelled?: boolean } = {},
): ActivityItem[] {
  const cancelled = (node: ExecutionTreeNode) =>
    node.status === "CANCELLED" ||
    node.events.some((event) => event.eventType === "RUN_CANCELLED");
  const turnCancelled = options.cancelled || cancelled(tree.root);
  let state = emptyActivity(Date.parse(tree.root.startedAt));
  const visit = (node: ExecutionTreeNode, isRoot: boolean) => {
    // 답 중 글 판단 줄은 도우미가 아니다. 사용자는 판단을 말풍선 한 줄로 보므로 작업 과정에 넣지 않는다(mid-turn-message 설계).
    if (!isRoot && isIntentJudgeNode(node)) return;
    const firstItem = state.items.length;
    const nodeCancelled = turnCancelled || cancelled(node);
    // 답이 끝난 뒤에도 도는 맡긴 실행은 실패가 아니라 결과를 다음 답으로 넘긴 것이다
    const handedOff =
      !isRoot && node.delegated === true && node.status === "RUNNING";
    if (!isRoot && node.events.length > 0)
      state = {
        ...state,
        items: append(state.items, {
          kind: "subagent",
          name: subagentLabel(node.agentName ?? node.agentCode, null),
          connector: null,
          detail: null,
          model: node.model,
          inputTokens: node.inputTokens,
          outputTokens: node.outputTokens,
          durationMs: node.latencyMs,
          state:
            node.status === "FAILED"
              ? "failed"
              : node.status === "SUCCEEDED"
                ? "done"
                : node.status === "CANCELLED"
                  ? "stopped"
                  : "running",
          pairKey: `${node.executionId}`,
          delegated: node.delegated === true ? true : undefined,
        }),
      };
    for (const event of node.events) {
      switch (event.eventType) {
        case "TOOL_STARTED":
        case "TOOL_COMPLETED":
          // 맡긴 실행의 도구 줄은 그 도우미 아래에 두고 같은 실행 안에서만 시작과 끝을 짝짓는다
          if (!isRoot && node.delegated === true) {
            state = applyDelegationActivity(state, {
              type: "delegation_activity",
              executionId: node.executionId,
              toolName: event.toolName,
              connector: event.connector ?? null,
              delegatedAgentName: event.delegatedAgentName ?? null,
              calledToolName: event.calledToolName ?? null,
              toolCallId: event.toolCallId ?? null,
              shownDetail: event.shownDetail,
              durationMs: event.durationMs,
              failed: event.failed,
              code: event.blocked ? BLOCKED_CODE : null,
              phase:
                event.eventType === "TOOL_STARTED" ? "started" : "completed",
            });
            break;
          }
          state = applyChatEvent(state, {
            type: "tool",
            toolName: event.toolName,
            connector: event.connector ?? null,
            delegatedAgentName: event.delegatedAgentName ?? null,
            toolCallId: event.toolCallId ?? null,
            calledToolName: event.calledToolName ?? null,
            shownDetail: event.shownDetail,
            durationMs: event.durationMs,
            failed: event.failed,
            code: event.blocked ? BLOCKED_CODE : null,
            phase: event.eventType === "TOOL_STARTED" ? "started" : "completed",
          });
          break;
        case "SUBAGENT_STARTED":
        case "SUBAGENT_COMPLETED":
          state = applyChatEvent(state, {
            type: "subagent",
            // 진행 중 줄과 같게 목표를 먼저 쓴다. 이름 칸에는 Hermes 의 id 가 올 수 있어 목표가 없을 때만 쓴다.
            goal: subagentLabel(
              event.detail?.trim() ? null : event.subagentName,
              event.detail,
            ),
            subagentId: event.hermesSessionId,
            model: event.model,
            inputTokens: event.inputTokens,
            outputTokens: event.outputTokens,
            durationMs: event.durationMs,
            failed: event.failed,
            phase:
              event.eventType === "SUBAGENT_STARTED" ? "started" : "completed",
          });
          break;
      }
    }
    state = {
      ...state,
      items: state.items.map((item, index) =>
        index < firstItem ||
        item.state !== "running" ||
        (options.running && !nodeCancelled)
          ? item
          : {
              ...item,
              state: nodeCancelled
                ? "stopped"
                : handedOff
                  ? "handed-off"
                  : item.kind === "subagent"
                    ? "result-missing"
                    : "unfinished",
            },
      ),
    };
    node.children.forEach((child) => visit(child, false));
  };
  visit(tree.root, true);
  return state.items;
}
