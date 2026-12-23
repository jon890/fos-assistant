import type {
  AutoSpecialist,
  BindingStatus,
  BoundAgent,
  ConnectionStatus,
} from "./connection.ts";
import { skippedSkillMessages, type SkippedSkill } from "./skipped-skill.ts";

/**
 * 연결 화면 맨 위의 안내다(docs/features/connectors/connector/flow.md 의 「연결 뒤 전문 에이전트에 붙이기」).
 *
 * - `attached`: 방금 등록이나 확인으로 새 전문 에이전트를 만들어 붙였다
 * - `using`: 막 연결했고 그 연결을 쓰는 전문 에이전트가 있다. 새로 붙였는지 알 수 없어 「붙였어요」 라고 하지 않는다
 * - `failed`: 저절로 만들기가 실패했다. 「다시 만들기」 를 둔다
 * - `offer`: 전문 에이전트가 없다(붙은 곳이 없거나 기본 비서뿐). 전문 에이전트 만들기를 권한다
 */
export type ConnectedNotice =
  | {
      kind: "attached" | "using";
      agentName: string;
      readiness: string;
      /** 안내가 가리키는 바인딩이다. 시작 단추와 셸 안내가 쓴다. */
      binding: BoundAgent;
    }
  | { kind: "failed" }
  | { kind: "offer" };

/**
 * 막 연결했는지와 상관없이 준비된 연결마다 안내를 정한다. 배포 전 연결, 사용자가 뗀 연결, 기본 비서에만 붙은 연결이 막다른 화면이 되지
 * 않게 하려는 것이다(docs/features/chat/single-chat-ui/design.md 의 DECISION39).
 *
 * @param primaryCode 요청자의 기본 비서 번호. 없거나 읽지 못했으면 null 이고, 그때는 모든 바인딩을 전문 에이전트로 본다
 */
export function connectedNotice(input: {
  status: ConnectionStatus;
  available: boolean;
  autoSpecialist: AutoSpecialist | null;
  bindings: readonly BoundAgent[];
  primaryCode: string | null;
  justConnected: boolean;
}): ConnectedNotice | null {
  if (input.status !== "READY" || !input.available) return null;
  if (input.autoSpecialist?.status === "FAILED") return { kind: "failed" };
  const specialists = input.bindings.filter(
    (binding) => binding.agentCode !== input.primaryCode,
  );
  const made =
    input.autoSpecialist?.status === "ATTACHED"
      ? specialists.find(
          (binding) => binding.agentCode === input.autoSpecialist?.agentCode,
        )
      : undefined;
  if (made)
    return {
      kind: "attached",
      agentName: made.agentName,
      readiness: boundReadiness(made),
      binding: made,
    };
  if (specialists.length === 0) return { kind: "offer" };
  if (!input.justConnected) return null;
  return {
    kind: "using",
    agentName: specialists[0].agentName,
    readiness: boundReadiness(specialists[0]),
    binding: specialists[0],
  };
}

/** 없앤 플러그인의 연결에 보이는 안내다. 연결 목록의 카드와 같은 문구다. */
export const CONNECTOR_REMOVED_MESSAGE = "지금은 쓸 수 없어요.";

/**
 * 붙인 직후 언제 쓸 수 있는지를 화면 말로 바꾼다. 반영은 모두 자동이고 관리자를 기다린다고 말하지 않는다.
 * 없앤 플러그인은 반영되지 않으므로 다른 조건보다 먼저 쓸 수 없다고 알린다.
 * 자동 반영이 실패했으면 그 사실을 알리고, 재시작 대기는 대화가 없는 틈을 기다려 조금 걸린다고 알린다.
 */
export function boundReadiness(view: {
  status: BindingStatus | null;
  restartRequired: boolean;
  applyFailed: boolean;
  removed?: boolean;
}): string {
  if (view.removed) return CONNECTOR_REMOVED_MESSAGE;
  if (view.applyFailed) return "반영하지 못했어요. 관리자에게 알렸어요.";
  if (view.restartRequired)
    return "자동으로 반영하고 있어요. 대화가 없는 틈에 반영돼서 조금 걸릴 수 있어요.";
  return view.status === "READY"
    ? "바로 쓸 수 있어요."
    : "몇 분 안에 자동으로 반영돼요.";
}

/** 실행 공간 때문에 빠진 스킬의 까닭 낱말이다. 이런 스킬이 있으면 시작 단계를 스킬 없이 열게 된다. */
const SANDBOX_REASONS = [
  "terminal_off",
  "sandbox_unregistered",
  "sandbox_env_missing",
];

/**
 * 연결 완료 안내의 시작 단추를 누를 수 있는가(docs/features/connectors/career-evidence/design.md 의 「시작 단추」).
 * 붙인 바인딩이 「바로 쓸 수 있어요」 이고 실행 공간 까닭으로 빠진 스킬이 없을 때만 참이다.
 */
export function startReady(view: {
  status: BindingStatus | null;
  restartRequired: boolean;
  applyFailed?: boolean;
  removed?: boolean;
  skippedSkills?: readonly SkippedSkill[];
}): boolean {
  if (
    view.status !== "READY" ||
    view.restartRequired ||
    view.applyFailed ||
    view.removed
  )
    return false;
  return !(view.skippedSkills ?? []).some((skipped) =>
    skipped.reasons.some((reason) => SANDBOX_REASONS.includes(reason)),
  );
}

export const NO_SHELL_MESSAGE =
  "이 에이전트에는 셸이 없어 일부 기능을 쓸 수 없어요.";

/**
 * 전문 에이전트의 셸 경고와 기능 제한 안내다(같은 설계의 「전문 에이전트의 셸」).
 *
 * @param terminalOn 그 에이전트에 `terminal` 이 켜졌는가. 읽지 못했으면 null 이고 셸 경고와 셸 없음 안내를 내지 않는다
 */
export function specialistLimits(input: {
  skipped: readonly SkippedSkill[];
  terminalOn: boolean | null;
}): { shellWarning: boolean; messages: string[] } {
  const shellWarning = input.terminalOn === true;
  if (input.skipped.length === 0) return { shellWarning, messages: [] };
  if (input.terminalOn === false)
    return { shellWarning, messages: [NO_SHELL_MESSAGE] };
  const messages = new Set<string>();
  for (const skipped of input.skipped)
    for (const message of skippedSkillMessages(skipped.reasons))
      messages.add(message);
  return { shellWarning, messages: [...messages] };
}
