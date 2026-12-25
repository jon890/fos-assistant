import type { components } from "../../build/contracts/control-plane.ts";
import type {
  ConnectionAttachment,
  BoundAgent,
  ConnectionStatus,
  ConnectorTool,
} from "./connection.ts";
import { boundReadiness } from "./connector-onboarding.ts";

/**
 * 연결하기 전과 뒤에 할 수 있는 일과 비밀값을 지키는 방법의 문구다. 요구와 문장은
 * `docs/features/connectors/connection-explain/spec.md` 가 갖는다. 서버가 하지 않는 일을 약속하는 말을 여기에 더하지 않는다.
 */

type ActionSummary = NonNullable<
  components["schemas"]["ConnectionActionSummary"]
>;

/** 예시 제목을 맡길 수 있는 일 한 줄로 잇는다. 예시가 없으면 null 이고 줄을 그리지 않는다. */
export function examplesSentence(titles: readonly string[]): string | null {
  return titles.length === 0
    ? null
    : `${titles.join(", ")} 같은 일을 맡길 수 있어요.`;
}

const ACTION_SENTENCES: Record<ActionSummary, string> = {
  READ_ONLY: "보기만 하고 바꾸지 않아요.",
  DIRECT: "부탁하면 묻지 않고 바로 하고, 한 일은 작업 기록에 남겨요.",
  APPROVED_ONLY: "주문은 한 건씩 승인한 뒤에만 해요.",
  MIXED:
    "돈이 나가는 일만 승인받고, 나머지는 부탁하면 바로 해요. 한 일은 작업 기록에 남겨요.",
  UNDECLARED: "부탁하면 묻지 않고 바로 해요.",
};

/** 서버가 고른 실행 방식의 문장이다. 모르면 null 이고 줄을 그리지 않는다. */
export function actionSentence(summary: ActionSummary | null): string | null {
  return summary === null ? null : ACTION_SENTENCES[summary];
}

/**
 * 비밀값을 받는 자리에 보일 지키는 방법이다.
 *
 * @param secretCopied 값의 사본이 에이전트 설정에도 남는가. 참이면 암호화해 저장한다고 말하지 않는다
 * @param provider 단추로 연결하면 로그인하는 서비스의 이름이다. 값을 직접 넣는 자리면 null 이다
 */
export function secretSentence(input: {
  secretCopied: boolean;
  provider: string | null;
}): string {
  if (input.secretCopied)
    return "넣은 값은 비서의 설정에도 저장돼요. 연결을 끊으면 지워요.";
  if (input.provider !== null)
    return `로그인은 ${input.provider} 화면에서 해서 비밀번호를 받지 않아요. 받은 접근 권한은 암호화해 저장하고 연결을 끊으면 지워요.`;
  return "비밀번호와 키는 암호화해 저장하고 화면에 다시 보여 주지 않아요. 연결을 끊으면 저장한 값을 지워요.";
}

/** 할 수 있는 일을 지금 쓸 수 있는지다. `reason` 은 머리 글 아래의 한 줄이고 없으면 null 이다. */
export type Abilities = {
  state: "DISCONNECTED" | "RECONNECT" | "WAITING" | "FAILED" | "READY";
  heading: string;
  reason: string | null;
};

const failed = (reason: string): Abilities => ({
  state: "FAILED",
  heading: "지금은 할 수 없는 일",
  reason,
});

const WAITING: Abilities = {
  state: "WAITING",
  heading: "곧 할 수 있는 일",
  reason: "몇 분 안에 쓸 수 있어요.",
};

/**
 * 연결의 지금 상태에서 할 수 있는 일의 머리 글을 정한다. 결과를 저장하지 않고 그릴 때마다 부른다.
 * 쓸 수 있는 바인딩이 하나라도 있으면 쓸 수 있다. 없으면 붙이지 못한 까닭을 기다림보다 먼저 본다. 멈춘 붙이기는 기다려도 풀리지 않는다.
 * 운영 목록에서 빠진 플러그인은 null 이고 그리지 않는다.
 */
export function abilities(input: {
  available: boolean;
  status: ConnectionStatus;
  reconnectRequired: boolean;
  bindings: readonly BoundAgent[];
  attachment: ConnectionAttachment | null;
  needsShell: boolean;
}): Abilities | null {
  if (!input.available) return null;
  if (input.status === "DISCONNECTED")
    return {
      state: "DISCONNECTED",
      heading: "연결하면 할 수 있는 일",
      reason: null,
    };
  // 확인을 통과하지 못한 연결은 기다려도 저절로 되지 않는다. 다시 연결하거나 확인해야 한다.
  if (input.reconnectRequired || input.status !== "READY")
    return {
      state: "RECONNECT",
      heading: "다시 연결하면 할 수 있는 일",
      reason: null,
    };
  const live = input.bindings.filter((binding) => !binding.removed);
  if (
    live.some(
      (binding) =>
        binding.status === "READY" &&
        !binding.restartRequired &&
        !binding.applyFailed,
    )
  )
    return { state: "READY", heading: "할 수 있는 일", reason: null };
  if (input.attachment?.status === "FAILED")
    return failed(
      input.needsShell
        ? "이 서비스를 쓸 에이전트를 준비하지 못했어요."
        : "비서에 붙이지 못했어요.",
    );
  if (live.some((binding) => !binding.applyFailed && !binding.installStalled))
    return WAITING;
  if (live.length > 0) return failed(boundReadiness(live[0]));
  // 독립 기능은 저절로 다시 붙지 않으므로 기다리라고 하지 않는다.
  return input.needsShell
    ? failed("이 서비스를 쓰는 에이전트가 없어요. 에이전트에 붙여 주세요.")
    : WAITING;
}

/** 묶음마다 처음 보이는 도구 수다. 나머지는 「모두 보기」 로 편다. */
export const TOOLS_SHOWN = 5;

export type ToolGroup = {
  kind: "VIEW" | "DIRECT" | "APPROVED";
  title: string;
  tools: ConnectorTool[];
};

const GROUP_TITLES: [ToolGroup["kind"], string][] = [
  ["VIEW", "볼 수 있는 것"],
  ["DIRECT", "부탁하면 바로 하는 일"],
  ["APPROVED", "승인한 뒤에만 하는 일"],
];

/** 도구를 실행하는 방식이다. 보호 선언이 열지 않은 돈 도구는 호출이 거절되므로 null 이다. */
function toolKind(tool: ConnectorTool): ToolGroup["kind"] | null {
  switch (tool.risk) {
    case "READ":
    case "SENSITIVE":
      return "VIEW";
    case "FINANCIAL":
    case "PURCHASE":
      return tool.guarded ? "APPROVED" : null;
    default:
      return "DIRECT";
  }
}

/** 도구를 하는 방식으로 묶는다. 빈 묶음은 빼고, 아직 쓸 수 없는 도구는 묶지 않고 수만 센다. */
export function toolGroups(tools: readonly ConnectorTool[]): {
  groups: ToolGroup[];
  blocked: number;
} {
  const groups = GROUP_TITLES.map(([kind, title]) => ({
    kind,
    title,
    tools: tools.filter((tool) => toolKind(tool) === kind),
  })).filter((group) => group.tools.length > 0);
  return {
    groups,
    blocked: tools.filter((tool) => toolKind(tool) === null).length,
  };
}
