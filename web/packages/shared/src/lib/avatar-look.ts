/**
 * 비서와 에이전트 캐릭터의 상태를 고른다(docs/features/chat/agent-avatar/design.md 의 「상태 고르기(PR2)」, 「얼굴의 모습(PR2)」,
 * 「맡긴 일 카드의 모습(PR3)」, 「결과 줄의 모습(PR3)」).
 *
 * <p>Node 테스트가 직접 부르므로 상대 import 만 쓴다(rule-59).
 */
import { toolKind } from "./tool-kind.ts";
import type { ConnectorToolName } from "./tool-label.ts";

/** 작업 과정 항목(`ActivityItem`) 가운데 상태를 고르는 데 쓰는 칸이다 */
export type LiveItem = {
  kind: string;
  name: string;
  state: string;
  connector: ConnectorToolName | null;
  /** 맡긴 실행의 도우미 줄과 그 도구 줄이다 */
  delegated?: boolean;
  /** 맡긴 실행 안의 도구 줄이면 그 도우미 줄의 키다 */
  parent?: string;
  calledToolName?: string;
};

/**
 * 캐릭터의 모습이다. 모든 아바타 팩이 일곱 모습을 모두 그리고, 무엇을 그리는지는 팩의 그림과 스타일이 정한다
 * (docs/features/chat/assistant-avatars/design.md 의 「팩」).
 */
export const AVATAR_MOODS = [
  "idle",
  "thinking",
  "tool",
  "browser",
  "waiting",
  "done",
  "failed",
] as const;

export type AvatarMood = (typeof AVATAR_MOODS)[number];

/**
 * 되풀이해 움직이는지(`loop`), 눈만 깜박이는지(`blink`), 멈췄는지(`still`), 한 번 움직이고 멈추는지(`once`)다.
 * `once` 는 끝남과 실패에만 쓴다(스펙 DECISION17).
 */
export type AvatarMotion = "loop" | "blink" | "still" | "once";

export type FaceLook = { mood: AvatarMood; motion: AvatarMotion };

/** 아무것도 돌지 않고 확인할 일도 없을 때의 얼굴이다 */
export const STILL_FACE: FaceLook = { mood: "idle", motion: "still" };

/**
 * 도는 답에서 비서가 지금 하는 일이다. 답이 돌지 않으면 null 이다.
 *
 * <p>답이 도는 것은 보내는 중이고 작업 과정이 있으며 아직 끝나지 않은 때다. 보내기와 지켜보기는 시작할 때 빈 작업 과정을 만든다.
 * 알약이 도는 동안과 같은 기준이라, 끝남 사건 뒤 이력을 다시 읽거나 스트림이 늦게 닫히는 동안은 돌지 않는다.
 *
 * <p>되묻기, 브라우저나 화면 조작, 그 밖의 도구, 도구 없음 순서로 앞의 것을 고른다(스펙 DECISION14).
 * 맡긴 실행의 도우미 줄과 그 도구 줄(`delegated`, `parent`)은 맡은 에이전트의 일이라 보지 않는다(설계 DECISION8).
 */
export function liveMood({
  sending,
  activity,
}: {
  sending: boolean;
  activity: { items: readonly LiveItem[]; endedAt: number | null } | null;
}): AvatarMood | null {
  if (!sending || activity === null || activity.endedAt !== null) return null;
  const running = (activity?.items ?? []).filter(
    (item) =>
      item.state === "running" &&
      item.parent === undefined &&
      item.delegated !== true &&
      (item.kind === "tool" || item.kind === "subagent"),
  );
  return runningMood(running);
}

/**
 * 지금 도는 줄들에서 모습을 고른다. 되묻기, 브라우저나 화면 조작, 그 밖의 도구, 도구 없음 순서다(스펙 DECISION14, DECISION23).
 * 비서의 답 자리와 맡긴 일 카드가 함께 쓴다.
 */
export function runningMood(running: readonly LiveItem[]): AvatarMood {
  const kinds = new Set(
    running.map((item) =>
      item.kind === "tool"
        ? toolKind(item.calledToolName ?? item.name, item.connector).id
        : "helper",
    ),
  );
  if (kinds.has("clarify")) return "waiting";
  if (kinds.has("browser") || kinds.has("computer")) return "browser";
  if (running.length > 0) return "tool";
  return "thinking";
}

/**
 * 위 막대와 넓은 화면 머리 줄 큰 얼굴의 모습이다(docs/features/chat/assistant-presence/spec.md 의 DECISION6).
 *
 * <p>답이 돌면 답 자리가 화면에 보이든 아니든 답 자리와 같은 상태로 움직인다.
 * 답이 돌지 않으면 확인할 일이 있을 때 사람을 기다리는 모습이고, 없으면 멈춘다.
 */
export function faceLook({
  live,
  needsAction,
}: {
  live: AvatarMood | null;
  needsAction: boolean;
}): FaceLook {
  if (live !== null) return { mood: live, motion: "loop" };
  return needsAction ? { mood: "waiting", motion: "loop" } : STILL_FACE;
}

/** 맡긴 일 카드의 상태다. `TaskCardState` 와 같은 값이다 */
type CardState =
  | "NEEDS_ACTION"
  | "RUNNING"
  | "TIMED_OUT"
  | "SUCCEEDED"
  | "FAILED"
  | "STOPPED"
  | "PLAN"
  | "DEFERRED";

/**
 * 맡긴 일 카드 캐릭터의 모습이다(스펙 REQ9, DECISION17, DECISION23).
 *
 * <p>진행 중이면 맡긴 실행에서 지금 도는 도구로, 확인 필요면 사람을 기다림이다. 끝남과 실패는 이 화면에서 진행 중을 본 카드만 한 번
 * 움직이고(`sawActive`), 처음부터 끝난 카드는 멈춘 표정이다. 그만둔 카드는 멈춘 기본 모습이다.
 */
export function taskLook({
  state,
  running,
  sawActive,
}: {
  state: CardState;
  running: readonly LiveItem[];
  sawActive: boolean;
}): FaceLook {
  switch (state) {
    case "RUNNING":
      return { mood: runningMood(running), motion: "loop" };
    case "NEEDS_ACTION":
      return { mood: "waiting", motion: "loop" };
    case "SUCCEEDED":
      return { mood: "done", motion: sawActive ? "once" : "still" };
    case "FAILED":
      return { mood: "failed", motion: sawActive ? "once" : "still" };
    case "TIMED_OUT":
    case "STOPPED":
    // 결제를 나중에 하기로 내린 카드는 할 일의 「지금 하기」 를 기다리며 멈춰 있다(payment-handoff 스펙 DECISION18).
    case "DEFERRED":
    // 시작하지 않은 계획 카드는 아무것도 돌지 않는다(plan-preview design 「카드 응답」).
    case "PLAN":
      return STILL_FACE;
  }
}

/**
 * 결과 도착 줄과 내장 위임 결과 줄 캐릭터의 모습이다(스펙 REQ10, DECISION17).
 * 열어 둔 대화에서 사건으로 받은 줄(`arrivedLive`)만 한 번 움직인다.
 */
export function resultLook({
  status,
  arrivedLive,
}: {
  status: string;
  arrivedLive: boolean;
}): FaceLook {
  const mood: AvatarMood =
    status === "SUCCEEDED" ? "done" : status === "FAILED" ? "failed" : "idle";
  if (mood === "idle") return STILL_FACE;
  return { mood, motion: arrivedLive ? "once" : "still" };
}

/** 맡긴 실행 번호마다 지금 도는 도구 줄이다. 맡긴 일 카드가 자기 실행의 줄을 꺼낸다 */
export type DelegatedTools = ReadonlyMap<number, readonly LiveItem[]>;

/** 맡긴 실행의 도구 사건(`delegation_activity`) 가운데 이 모듈이 읽는 칸이다 */
type DelegatedToolEvent = {
  executionId?: number | null;
  toolName?: string | null;
  calledToolName?: string | null;
  connector?: ConnectorToolName | null;
  phase?: "started" | "completed" | null;
};

/**
 * 맡긴 실행의 도구 사건 하나를 실행 번호마다의 도는 도구 줄에 넣는다(설계 「맡긴 일 카드의 모습(PR3)」).
 *
 * <p>시작이면 줄을 더하고, 끝이면 같은 이름의 가장 앞 줄을 뺀다. 흐르는 사건에는 호출 id 가 없어 이름으로 짝을 짓는다.
 * 짝이 없는 끝 사건은 버린다. 도는 답이 끝난 뒤에도 모은다. 맡긴 일은 답보다 오래 돈다.
 */
export function applyDelegatedTool(
  state: DelegatedTools,
  event: DelegatedToolEvent,
): DelegatedTools {
  const executionId = event.executionId;
  if (executionId == null) return state;
  const name = event.toolName ?? "도구";
  const items = state.get(executionId) ?? [];
  let next: readonly LiveItem[];
  if (event.phase === "completed") {
    const index = items.findIndex((item) => item.name === name);
    if (index < 0) return state;
    next = items.filter((_, position) => position !== index);
  } else {
    next = [
      ...items,
      {
        kind: "tool",
        name,
        state: "running",
        connector: event.connector ?? null,
        calledToolName: event.calledToolName ?? undefined,
      },
    ];
  }
  const copy = new Map(state);
  copy.set(executionId, next);
  return copy;
}

/** 상태 갱신 함수로 넘길 `applyDelegatedTool` 이다 */
export function withDelegatedTool(
  event: DelegatedToolEvent,
): (state: DelegatedTools) => DelegatedTools {
  return (state) => applyDelegatedTool(state, event);
}
