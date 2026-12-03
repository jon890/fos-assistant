import type { SkippedSkill } from "@/lib/skipped-skill";
import type { ScheduledTaskState } from "@/lib/connection-scheduled-tasks";
import type { ConnectorRelease } from "@/lib/connection-release";
import type {
  ConnectionAuth,
  ConnectionOAuthRevoke,
  ConnectorOAuth,
} from "@/lib/connection-oauth";

export type ConnectionStatus = "DISCONNECTED" | "PENDING" | "READY";

/**
 * 에이전트에 붙인 연결의 상태다. 붙인 직후는 반영이 확인될 때까지 `PENDING` 이다.
 * 반영은 Control Plane 이 스스로 확인한다. 관리자 「다시 확인」 은 자동 반영이 실패했을 때만 쓴다.
 */
export type BindingStatus = "PENDING" | "READY";

/** 연결 뒤 전문 에이전트를 저절로 붙인 결과다. 등록과 「연결 다시 확인」 응답에만 있다. */
export type AutoSpecialist = {
  status: "ATTACHED" | "SKIPPED" | "FAILED";
  agentCode: string | null;
  agentName: string | null;
  reason: string | null;
};

/** 연결이 붙은 에이전트 하나다. `restartRequired` 면 공유 gateway 재시작을 기다리고, `applyFailed` 면 자동 반영이 실패했다. */
export type BoundAgent = {
  agentCode: string;
  agentName: string;
  status: BindingStatus;
  restartRequired: boolean;
  applyFailed: boolean;
  /** 이 에이전트에 설치하지 못한 에이전트용 스킬이다. 옛 Control Plane 은 내지 않고 빈 목록으로 읽는다. */
  skippedSkills?: SkippedSkill[];
};

/** 연결 완료 안내의 시작 단추가 쓰는 사례다. 누르면 `prompt` 를 기본 대화에 보낸다. */
export type StartUseCase = { title: string; prompt: string };

/** 플러그인 manifest 의 칸 한 개다. 입력 칸은 이 목록으로 그린다. */
export type ConnectorField = {
  key: string;
  label: string;
  description: string | null;
  secret: boolean;
  required: boolean;
  pattern: string | null;
  hasOptions: boolean;
  autoSelectSingle: boolean;
};

export type ToolRisk =
  "READ" | "SENSITIVE" | "WRITE" | "DESTRUCTIVE" | "FINANCIAL" | "PURCHASE";
export type ToolApproval = "NONE" | "REQUIRED" | "ALWAYS";

/**
 * 플러그인이 선언한 도구 한 개다. 화면은 `name` 을 보이지 않고 `title` 과 `summary` 만 보인다.
 * `grant` 는 승인하면서 그 도구에 상시 허락을 줄 수 있는지다.
 */
export type ConnectorTool = {
  name: string;
  title: string | null;
  risk: ToolRisk;
  approval: ToolApproval;
  grant: boolean;
  /** 옛 응답은 요약이 없을 수 있다. */
  summary?: string | null;
  guarded?: boolean;
};

/** 연결 목록의 카드 한 장이다. `available` 이 거짓이면 운영 목록에서 빠진 플러그인다. */
export type ConnectorSummary = {
  id: string;
  title: string;
  description: string;
  /** `data:image/svg+xml` 나 `data:image/png` 의 base64 글이다. 옛 Control Plane 은 내지 않는다. */
  icon: string | null;
  /** 서비스 소개 주소(`https://`)다. 옛 Control Plane 은 내지 않는다. */
  link: string | null;
  /** 플러그인 README 주소다. 옛 Control Plane은 내지 않는다. */
  readmeUrl?: string | null;
  /** 첫 링크의 종류다. `own` 은 직접 만든 서비스라 목록 카드에 「서비스 열기」 를 보인다. 옛 응답은 service로 읽는다. */
  linkKind?: "service" | "project" | "own";
  tier?: "stable" | "experimental"; // 연결 화면의 구역이다. 옛 응답은 실험으로 읽는다.
  fields: ConnectorField[];
  tools: ConnectorTool[];
  myStatus: ConnectionStatus;
  available: boolean;
  /** 이 연결을 붙인 내 에이전트들이다. */
  bindings: BoundAgent[];
  /** `assistant.json` 이 없는 표준 플러그인인가. 그 도구는 모두 쓸 때마다 확인한다. 옛 Control Plane 은 내지 않고 거짓으로 읽는다. */
  standardPlugin: boolean;
  /** 연결 하나를 에이전트 하나에만 붙이는가. 옛 Control Plane 은 내지 않고 거짓으로 읽는다. */
  singleBinding?: boolean;
  /** 사용자 브라우저를 쓰는 플러그인인가. 대화의 「에이전트 화면 보기」 단추가 쓴다. 옛 Control Plane 은 내지 않고 거짓으로 읽는다. */
  ownerBrowser?: boolean;
  /** 단추 연결(OAuth)을 선언한 플러그인만 있다. 옛 Control Plane 과 선언하지 않은 플러그인은 null 이다. */
  oauth?: ConnectorOAuth | null;
  /** 플러그인이 고른 시작 사례다. 고르지 않았거나 옛 Control Plane 이면 null 이다. */
  startUseCase?: StartUseCase | null;
  /** 셸이 필요한 플러그인인가. 연결 완료 안내가 전문 에이전트의 셸 상태를 읽는다. 옛 Control Plane 은 내지 않고 거짓으로 읽는다. */
  needsShell?: boolean;
} & Partial<ConnectorRelease>;

export type ConnectorOption = { value: string; label: string };

/** 현재 사용자의 연결 상태다. 비밀 원문은 이 형식에 없고 앞부분만 있다. */
export type ConnectorConnection = {
  connectorId: string;
  status: ConnectionStatus;
  secretPrefixes: Record<string, string>;
  values: Record<string, string>;
  checkedAt: string | null;
  /** 이 연결을 붙인 에이전트들이다. 재시작 대기는 연결이 아니라 붙은 에이전트마다 있다. */
  bindings: BoundAgent[];
  /** 플러그인이 선언하지 않아 쓰지 않는 도구의 수다. */
  undeclaredTools: number;
  /** 표준 플러그인 연결의 마지막 확인에서 받은 도구 수다. 표준 플러그인이 아니거나 확인 전이면 null 이다. */
  listedTools: number | null;
  /** 그 가운데 서버가 읽기만 한다고 표시한 도구 수다. 한 번 승인한 뒤 계속 허락할 수 있다. */
  readOnlyTools: number | null;
  auth?: ConnectionAuth;
  oauthRevoke?: ConnectionOAuthRevoke | null;
  /** 등록과 「연결 다시 확인」 응답에만 있다. 옛 Control Plane 은 내지 않는다. */
  autoSpecialist?: AutoSpecialist | null;
  /** 그 플러그인이 선언한 정기 작업의 상태다. 옛 Control Plane 은 내지 않는다. */
  scheduledTasks?: ScheduledTaskState[];
};

/**
 * 관리자가 보는 같은 그룹 사용자의 바인딩 한 줄이다.
 * `restartRequiredSince` 는 다시 확인 요청에 그대로 돌려보낸다. `recheckable` 은 「다시 확인」 단추를 보일 줄이고
 * Control Plane 이 정한다(자동 반영이 실패했거나 대기가 24시간을 넘었다).
 */
export type AdminConnection = {
  connectorId: string;
  userId: number;
  displayName: string | null;
  agentCode: string;
  status: BindingStatus;
  restartRequired: boolean;
  restartRequiredSince: string | null;
  undeclaredTools: number;
  applyFailed: boolean;
  waitingSince: string | null;
  recheckable: boolean;
};

export const CONNECTOR_ID_PATTERN = /^[a-z0-9][a-z0-9-]{0,63}$/;
export const FIELD_KEY_PATTERN = /^[a-z][a-z0-9_]{0,31}$/;

/** 브라우저와 서버 라우트가 같이 쓰는 오류 문구다. Control Plane 의 오류 원문은 쓰지 않는다. */
export const CONNECTION_ERROR_MESSAGES: Record<string, string> = {
  CONNECTOR_CREDENTIAL_REJECTED: "입력한 값을 확인하지 못했어요.",
  CONNECTOR_FORBIDDEN: "이 값으로는 쓸 수 없어요.",
  CONNECTOR_UNAVAILABLE: "서비스에 닿지 못했어요. 잠시 뒤 다시 해 주세요.",
  CONNECTOR_OPERATION_FAILED: "연결을 마치지 못했어요.",
  CONNECTOR_NOT_FOUND: "찾을 수 없는 서비스예요.",
  CONNECTOR_RATE_LIMITED: "요청이 많아요. 잠시 뒤 다시 해 주세요.",
  CONNECTOR_ACTION_EXECUTING:
    "승인한 동작을 실행하는 중이에요. 끝난 뒤 다시 시도해 주세요.",
  CONNECTOR_NOT_CONNECTED: "서비스 연결에서 연결을 확인해 주세요.",
  // 연결 값을 암호화해 저장할 수 없다(KEK 가 없다). 다시 해도 같으니 관리자에게 알리게 한다.
  SECRET_STORE_UNAVAILABLE:
    "지금은 연결 값을 저장할 수 없어요. 관리자에게 알려 주세요.",
  CONNECTOR_OAUTH_NOT_CONFIGURED:
    "관리자가 아직 단추 연결을 설정하지 않았어요. 값을 직접 입력해 연결해 주세요.",
  CONNECTOR_PROFILE_NOT_READY:
    "이 에이전트는 아직 연결을 받을 준비가 되지 않았어요. 관리자에게 알려 주세요.",
  CONNECTOR_BIND_CONFLICT: "이 에이전트의 다른 연결이나 스킬과 이름이 겹쳐요.",
  CONNECTOR_SINGLE_BINDING:
    "이 연결은 다른 에이전트에 붙어 있어요. 그 에이전트에서 뗀 뒤 붙여 주세요.",
  AGENT_SANDBOX_UNAVAILABLE:
    "격리된 실행 공간이 준비된 에이전트에만 붙일 수 있어요. 관리자에게 알려 주세요.",
  SKILL_NAME_TAKEN: "이 에이전트의 다른 연결이나 스킬과 이름이 겹쳐요.",
  CONNECTOR_RESTART_AGAIN:
    "재시작한 뒤에 다시 설치됐어요. 한 번 더 재시작한 뒤 눌러 주세요.",
  CONNECTOR_RESTART_NOT_DONE: "아직 공유 gateway 가 재시작되지 않았어요.",
  CONNECTOR_INSTALL_MISMATCH:
    "설치 상태가 맞지 않아요. 서버 로그에서 까닭을 확인해 주세요.",
  CONNECTOR_TOOLS_UNVERIFIED:
    "도구를 확인하지 못했어요. 연결 값과 서비스 상태를 확인해 주세요.",
  CONNECTOR_APPLY_SCHEDULED: "아직 반영 중이에요. 몇 분 뒤 다시 눌러 주세요.",
  AGENT_CONNECTIONS_REQUIRE_PRIVATE: "비공개 에이전트에만 붙일 수 있어요.",
  AGENT_NOT_FOUND: "에이전트가 없거나 이 계정에서 사용할 수 없어요.",
  AGENT_BUSY: "다른 설정 변경이 끝날 때까지 기다린 뒤 다시 시도해 주세요.",
  FORBIDDEN: "이 작업을 관리할 수 없어요.",
  UNAUTHENTICATED: "로그인이 필요해요.",
  VALIDATION_FAILED: "입력 형식을 확인해 주세요.",
  AGENT_LIMIT_REACHED: "에이전트는 5개까지 만들 수 있어요",
  HERMES_PROVISION_FAILED: "에이전트를 만들지 못했어요. 다시 시도해 주세요.",
  HERMES_UNAVAILABLE: "에이전트 서버에 닿지 못했어요. 잠시 뒤 다시 해 주세요.",
};

const FALLBACK_MESSAGE = "요청을 처리하지 못했어요.";

export function connectionErrorMessage(code: string): string {
  return Object.hasOwn(CONNECTION_ERROR_MESSAGES, code)
    ? CONNECTION_ERROR_MESSAGES[code]
    : FALLBACK_MESSAGE;
}

export type ConnectionFailure = { ok: false; code: string; message: string };

export type ConnectionCallResult<T> = { ok: true; data: T } | ConnectionFailure;

export async function connectionCall<T>(
  path: string,
  init?: { method: string; body?: unknown },
): Promise<ConnectionCallResult<T>> {
  try {
    const response = await fetch(path, {
      method: init?.method,
      headers:
        init?.body === undefined
          ? undefined
          : { "Content-Type": "application/json" },
      body: init?.body === undefined ? undefined : JSON.stringify(init.body),
      cache: "no-store",
    });
    const body: unknown = await response.json().catch(() => null);
    if (response.ok) return { ok: true, data: body as T };
    const code =
      typeof body === "object" &&
      body !== null &&
      "code" in body &&
      typeof body.code === "string"
        ? body.code
        : "";
    return { ok: false, code, message: connectionErrorMessage(code) };
  } catch {
    return {
      ok: false,
      code: "CONNECTOR_UNAVAILABLE",
      message: "연결하지 못했어요. 잠시 뒤 다시 해 주세요.",
    };
  }
}

export const readConnectors = () =>
  connectionCall<ConnectorSummary[]>("/api/connectors");

export const readConnection = (id: string) =>
  connectionCall<ConnectorConnection>(`/api/connections/${id}`);

export const readOptions = (
  id: string,
  fieldKey: string,
  values: Record<string, string>,
) =>
  connectionCall<ConnectorOption[]>(
    `/api/connections/${id}/options/${fieldKey}`,
    {
      method: "POST",
      body: { values },
    },
  );

export const registerConnection = (
  id: string,
  values: Record<string, string>,
) =>
  connectionCall<ConnectorConnection>(`/api/connections/${id}`, {
    method: "POST",
    body: { values },
  });

export const checkConnection = (id: string) =>
  connectionCall<ConnectorConnection>(`/api/connections/${id}/check`, {
    method: "POST",
  });

export const disconnectConnection = (id: string) =>
  connectionCall<ConnectorConnection>(`/api/connections/${id}`, {
    method: "DELETE",
  });

export const readAdminConnections = () =>
  connectionCall<AdminConnection[]>("/api/admin/connections");

/** 관리자 다시 확인이다. 목록에서 받은 재시작 대기 시작 시각을 그대로 돌려보낸다. */
export const confirmAdminConnection = (connection: AdminConnection) =>
  connectionCall<unknown>(
    `/api/admin/agents/${connection.agentCode}/connections/${connection.connectorId}/confirm`,
    {
      method: "POST",
      body: { restartRequiredSince: connection.restartRequiredSince },
    },
  );

/** 연결 상태를 화면에 보이는 말로 바꾼다. 바인딩의 반영 상태는 `bindingStateLabel` 이 맡는다. */
export function connectionStatusLabel(status: ConnectionStatus): string {
  return { DISCONNECTED: "연결 안 됨", PENDING: "준비 중", READY: "연결됨" }[
    status
  ];
}

/**
 * 붙인 바인딩의 상태 배지 글이다. 자동 반영이 실패한 줄만 「반영 실패」 이고, 재시작 대기를 포함해 반영 중인 줄은
 * 「붙이는 중」 이다. 반영 중의 자세한 안내는 `boundReadiness` 가 맡는다.
 */
export function bindingStateLabel(view: {
  status: BindingStatus | null;
  restartRequired: boolean;
  applyFailed?: boolean;
}): string {
  if (view.status === "READY" && !view.restartRequired) return "붙음";
  return view.applyFailed ? "반영 실패" : "붙이는 중";
}

const TOOL_RISK_LABELS: Record<ToolRisk, string> = {
  READ: "조회",
  SENSITIVE: "민감한 조회",
  WRITE: "쓰기",
  DESTRUCTIVE: "되돌리기 어려운 쓰기",
  FINANCIAL: "결제",
  PURCHASE: "구매",
};

export function toolRiskLabel(risk: ToolRisk): string {
  return TOOL_RISK_LABELS[risk];
}

/** 도구를 쓸 수 없으면 참이다. 막힌 위험도이거나 승인 방식이 `ALWAYS` 라 설치가 모델에게서 뺀 도구다. 금융 보호로 여는 도구(`guarded`, 옛 응답에는 없다)는 준비 뒤 승인 카드로 실행하므로 막힌 도구가 아니다. */
export function toolBlocked(tool: ConnectorTool): boolean {
  if (tool.guarded === true) return false;
  return (
    tool.risk === "DESTRUCTIVE" ||
    tool.risk === "FINANCIAL" ||
    tool.risk === "PURCHASE" ||
    tool.approval === "ALWAYS"
  );
}

/**
 * 도구를 호출할 때 일어나는 일을 사용자에게 보이는 말로 바꾼다. 쓸 수 없는 도구가 승인 방식보다 앞선다.
 * 상시 허락을 줄 수 없는 도구는 호출마다 승인을 받는다.
 */
export function toolPolicyLabel(tool: ConnectorTool): string {
  if (toolBlocked(tool)) return "아직 쓸 수 없어요";
  if (tool.approval === "NONE") return "바로 실행해요";
  return tool.grant ? "실행 전에 물어봐요" : "실행할 때마다 물어봐요";
}

const ICON_DATA_URL =
  /^data:image\/(svg\+xml|png);base64,[A-Za-z0-9+/]+={0,2}$/;

/**
 * 서버가 검증한 아이콘도 화면이 한 번 더 모양을 본다. 모양이 틀리면 null 이라 기본 아이콘으로 그린다.
 * `<img>` 의 `src` 로만 쓰므로 SVG 안의 스크립트는 실행되지 않는다.
 */
export function connectorIconSrc(
  icon: string | null | undefined,
): string | null {
  return icon && ICON_DATA_URL.test(icon) ? icon : null;
}

/** 로그인 정보가 없는 `https://` 주소만 링크로 쓴다. 그 밖에는 null 이라 링크를 그리지 않는다. */
export function connectorLinkHref(
  link: string | null | undefined,
): string | null {
  if (!link) return null;
  try {
    const url = new URL(link);
    if (url.protocol !== "https:" || url.username || url.password) return null;
    return url.href;
  } catch {
    return null;
  }
}

/** 카드 링크는 Python·Java와 같은 ASCII 모양과 500자 상한으로 검사한다. 로그인 안내 주소의 계약과는 별개다. */
export function connectorAppearanceLinkHref(
  link: string | null | undefined,
): string | null {
  const shape =
    /^https:\/\/[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?(?:\.[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?)*(?::[0-9]{1,5})?(?:[/?#](?:[A-Za-z0-9\-._~!$&'()*+,;=:@/?#]|%[0-9A-Fa-f]{2})*)?$/;
  if (!link || link.length > 500 || shape.exec(link)?.[0] !== link) return null;
  return connectorLinkHref(link);
}

const TOOL_RISK_ORDER: ToolRisk[] = [
  "READ",
  "SENSITIVE",
  "WRITE",
  "DESTRUCTIVE",
  "FINANCIAL",
  "PURCHASE",
];

/** 위험도별 도구 수다. 위험도 순서로 늘어놓고 0개인 것은 뺀다. */
export function toolRiskCounts(
  tools: ConnectorTool[],
): { risk: ToolRisk; label: string; count: number }[] {
  return TOOL_RISK_ORDER.map((risk) => ({
    risk,
    label: toolRiskLabel(risk),
    count: tools.filter((tool) => tool.risk === risk).length,
  })).filter(({ count }) => count > 0);
}
