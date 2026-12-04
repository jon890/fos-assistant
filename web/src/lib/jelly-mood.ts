/**
 * 젤리 캐릭터의 상태를 고른다(docs/features/chat/agent-avatar/design.md 의 「상태 고르기(PR2)」, 「얼굴의 모습(PR2)」).
 *
 * <p>Node 테스트가 직접 부르므로 상대 import 만 쓴다(rule-59).
 */
import { toolKind } from "./tool-kind.ts";
import type { ConnectorToolName } from "./tool-label.ts";

/** 작업 과정 항목(`ActivityItem`) 가운데 상태를 고르는 데 쓰는 칸이다 */
type LiveItem = {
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

/** 캐릭터의 모습이다. 무엇을 그리는지는 `AgentJelly` 와 globals.css 의 젤리 절이 정한다 */
export type JellyMood =
  "idle" | "thinking" | "tool" | "browser" | "waiting" | "done" | "failed";

/** 되풀이해 움직이는지(`loop`), 눈만 깜박이는지(`blink`), 멈췄는지(`still`)다 */
export type JellyMotion = "loop" | "blink" | "still";

export type FaceLook = { mood: JellyMood; motion: JellyMotion };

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
}): JellyMood | null {
  if (!sending || activity === null || activity.endedAt !== null) return null;
  const running = (activity?.items ?? []).filter(
    (item) =>
      item.state === "running" &&
      item.parent === undefined &&
      item.delegated !== true &&
      (item.kind === "tool" || item.kind === "subagent"),
  );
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
 * 위 막대와 넓은 화면 머리 줄 얼굴의 모습이다(스펙 DECISION5).
 *
 * <p>답이 돌고 답 자리 캐릭터가 보이면 눈만 깜박이고, 보이지 않으면 답 자리와 같은 상태로 움직인다.
 * 답이 돌지 않으면 확인할 일이 있을 때 사람을 기다리는 모습이고, 없으면 멈춘다.
 */
export function faceLook({
  live,
  answerVisible,
  needsAction,
}: {
  live: JellyMood | null;
  answerVisible: boolean;
  needsAction: boolean;
}): FaceLook {
  if (live !== null)
    return answerVisible
      ? { mood: "idle", motion: "blink" }
      : { mood: live, motion: "loop" };
  return needsAction ? { mood: "waiting", motion: "loop" } : STILL_FACE;
}
