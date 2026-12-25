import {
  bindingUnconfirmed,
  type AutoSpecialist,
  type BindingStatus,
  type BoundAgent,
  type ConnectionStatus,
} from "./connection.ts";
import { skippedSkillMessages, type SkippedSkill } from "./skipped-skill.ts";

/**
 * 연결 화면 맨 위의 안내다(docs/features/connectors/connector/flow.md 의 「연결 뒤 붙이기」).
 *
 * - `connected`: 방금 붙였거나 막 연결했다. 비서가 쓰는지, 다른 에이전트가 쓰는지와 사용 시점을 알린다
 * - `stopped`: 방금 붙였거나 막 연결했지만 그 바인딩의 반영이 실패했거나, 첫 설치가 멈췄거나, 쓸 수 있는지 확인하지 못했다. 쓴다는 말 없이 실패만 알린다
 * - `waiting`: 준비됐는데 붙은 곳이 없다. 서버가 다음 주기에 붙인다
 * - `failed`: 붙이지 못했다. 까닭과 다시 붙이는 단추를 둔다
 */
export type ConnectedNotice =
  | {
      kind: "connected";
      text: string;
      /** 안내가 가리키는 바인딩이다. 시작 단추와 셸 안내가 쓴다. */
      binding: BoundAgent;
    }
  | { kind: "stopped"; text: string }
  | { kind: "waiting"; text: string; binding: null }
  | { kind: "failed"; title: string; reason: string | null };

/**
 * 준비된 연결의 안내를 정한다. 붙은 곳이 있으면 방금 붙였거나 막 연결했을 때만 보인다.
 *
 * @param primaryCode 요청자의 기본 비서 번호. 없거나 읽지 못했으면 null 이고, 그때는 붙은 에이전트를 이름으로만 알린다
 */
export function connectedNotice(input: {
  status: ConnectionStatus;
  available: boolean;
  autoSpecialist: AutoSpecialist | null;
  bindings: readonly BoundAgent[];
  primaryCode: string | null;
  justConnected: boolean;
  needsShell: boolean;
}): ConnectedNotice | null {
  if (input.status !== "READY" || !input.available) return null;
  const auto = input.autoSpecialist;
  if (auto?.status === "FAILED")
    return {
      kind: "failed",
      title: input.needsShell
        ? "이 서비스를 쓸 에이전트를 준비하지 못했어요"
        : "비서에 붙이지 못했어요",
      reason: auto.reason,
    };
  if (isAwaitingAttach(input))
    return {
      kind: "waiting",
      text: "아직 비서에 붙지 않았어요. 몇 분 안에 자동으로 붙어요.",
      binding: null,
    };
  const [first] = input.bindings;
  if (!first) return null;
  const attached = auto?.status === "ATTACHED";
  if (!attached && !input.justConnected) return null;
  const binding =
    (attached
      ? input.bindings.find((item) => item.agentCode === auto.agentCode)
      : undefined) ??
    input.bindings.find((item) => item.agentCode === input.primaryCode) ??
    first;
  if (bindingStopped(binding))
    return { kind: "stopped", text: boundReadiness(binding) };
  return { kind: "connected", text: connectedText(input, binding), binding };
}

/**
 * 준비된 연결이 붙은 곳이 없어 서버가 다음 주기에 비서에 붙이기를 기다리는가. 화면은 이동안 연결을 다시 읽는다.
 * 독립 기능 플러그인은 서버가 저절로 붙이지 않으므로 기다리지 않는다.
 */
export function isAwaitingAttach(input: {
  status: ConnectionStatus;
  available: boolean;
  autoSpecialist: AutoSpecialist | null;
  bindings: readonly BoundAgent[];
  needsShell: boolean;
}): boolean {
  return (
    input.status === "READY" &&
    input.available &&
    input.autoSpecialist?.status !== "FAILED" &&
    input.bindings.length === 0 &&
    !input.needsShell
  );
}

/** 기다려도 저절로 쓸 수 있게 되지 않는 바인딩인가. 반영이 실패했거나, 설치가 멈췄거나, 확인하지 못한 채 남은 것이다. */
export function bindingStopped(binding: BoundAgent): boolean {
  return (
    binding.applyFailed || binding.installStalled || bindingUnconfirmed(binding)
  );
}

/** 누가 이 서비스를 쓰는지와 언제 쓸 수 있는지를 잇는다. */
function connectedText(
  input: { primaryCode: string | null },
  binding: BoundAgent,
): string {
  const readiness = boundReadiness(binding);
  if (binding.agentCode === input.primaryCode)
    return `연결한 서비스는 비서가 직접 써요. ${readiness}`;
  const user = `「${binding.agentName}」에서 이 서비스를 써요.`;
  return input.primaryCode === null
    ? `${user} ${readiness}`
    : `${user} 비서에게 부탁하면 이 에이전트에게 맡겨요. ${readiness}`;
}

/** 없앤 플러그인의 연결에 보이는 안내다. 연결 목록의 카드와 같은 문구다. */
export const CONNECTOR_REMOVED_MESSAGE = "지금은 쓸 수 없어요.";

/**
 * 붙인 직후 언제 쓸 수 있는지를 화면 말로 바꾼다. 반영은 모두 자동이고 관리자를 기다린다고 말하지 않는다.
 * 없앤 플러그인은 반영되지 않으므로 다른 조건보다 먼저 쓸 수 없다고 알린다.
 * 자동 반영이 실패했거나 첫 설치가 실패해 멈췄으면 그 사실을 알리고, 재시작 대기는 대화가 없는 틈을 기다려 조금 걸린다고 알린다.
 */
export function boundReadiness(view: {
  status: BindingStatus | null;
  restartRequired: boolean;
  applyFailed: boolean;
  removed?: boolean;
  installStalled: boolean;
  preparing: boolean;
}): string {
  if (view.removed) return CONNECTOR_REMOVED_MESSAGE;
  if (view.applyFailed) return "반영하지 못했어요. 관리자에게 알렸어요.";
  if (view.installStalled)
    return "붙이지 못했어요. 「연결 다시 확인」 을 눌러 주세요.";
  if (view.restartRequired)
    return "자동으로 반영하고 있어요. 대화가 없는 틈에 반영돼서 조금 걸릴 수 있어요.";
  if (bindingUnconfirmed(view))
    return "쓸 수 있는지 확인하지 못했어요. 「연결 다시 확인」 을 눌러 주세요.";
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
  applyFailed: boolean;
  removed: boolean;
  skippedSkills: readonly SkippedSkill[];
}): boolean {
  if (
    view.status !== "READY" ||
    view.restartRequired ||
    view.applyFailed ||
    view.removed
  )
    return false;
  return !view.skippedSkills.some((skipped) =>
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
