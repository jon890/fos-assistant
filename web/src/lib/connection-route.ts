import { toolText } from "@/lib/connector-tool-text";
import { NextResponse } from "next/server";
import type { ControlPlaneResult } from "@/lib/control-plane-result";
import { isAgentConnectionBlock } from "@/lib/agent-connections-block";
import type * as Agent from "@/lib/agent-connection";
import {
  CONNECTION_ERROR_MESSAGES,
  CONNECTOR_ID_PATTERN,
  FIELD_KEY_PATTERN,
  connectionErrorMessage,
  connectorIconSrc,
  connectorAppearanceLinkHref,
  type ConnectorCompanion,
  type ConnectorTool,
  type ToolApproval,
  type ToolRisk,
} from "@/lib/connection";
import { readJsonBody } from "@/lib/json-body";
import { AGENT_CODE_PATTERN } from "@/lib/agent";
import { safeConnectionExtras, safeOAuth } from "@/lib/connection-oauth";
import { safeSkippedSkills, safeStartFields } from "@/lib/connection-start";
import { safeRelease } from "@/lib/connection-release";

/** Control Plane 의 오류 본문을 브라우저에 그대로 전달하지 않는다. 표에 없는 코드는 연결 실패로 바꾼다. */
export function connectionResponse<T>(result: ControlPlaneResult<T>) {
  if (!result.ok) {
    const code = Object.hasOwn(CONNECTION_ERROR_MESSAGES, result.code)
      ? result.code
      : "CONNECTOR_OPERATION_FAILED";
    return NextResponse.json(
      { code, message: connectionErrorMessage(code) },
      { status: result.status },
    );
  }
  return NextResponse.json(result.data, { status: result.status });
}

export function invalidConnectionRequest() {
  return NextResponse.json(
    {
      code: "VALIDATION_FAILED",
      message: connectionErrorMessage("VALIDATION_FAILED"),
    },
    { status: 400 },
  );
}

export function isConnectorId(value: string): boolean {
  return CONNECTOR_ID_PATTERN.test(value);
}

export function isFieldKey(value: string): boolean {
  return FIELD_KEY_PATTERN.test(value);
}

/** 요청 본문의 `values` 만 읽는다. 문자열이 아닌 값이 하나라도 있으면 거절한다. */
export async function readValuesBody(
  request: Request,
): Promise<Record<string, string> | null> {
  const parsed = await readJsonBody(request);
  if (!parsed.ok) return null;
  const values = parsed.body.values;
  if (!values || typeof values !== "object" || Array.isArray(values))
    return null;
  const entries = Object.entries(values);
  if (entries.some(([, value]) => typeof value !== "string")) return null;
  return Object.fromEntries(entries) as Record<string, string>;
}

type Kind =
  | "catalog"
  | "connection"
  | "options"
  | "admin"
  | "agentConnections"
  | "agentConnection"
  | "adminAgentConnection"
  | "none";

/** 비정상 응답 본문 때문에 Control Plane 호출 자체가 던져도 고정 오류로 돌린다. 호출은 계약 경로의 `callContract` 다. */
export async function connectorCall<T>(
  target: () => Promise<ControlPlaneResult<unknown>>,
  kind: Kind,
) {
  try {
    const result = await target();
    if (!result.ok) return result;
    return { ...result, data: safeData(kind, result.data) as T };
  } catch {
    return {
      ok: false as const,
      status: 502,
      code: "CONNECTOR_OPERATION_FAILED",
      message: "",
    };
  }
}

function safeData(kind: Kind, value: unknown) {
  switch (kind) {
    case "catalog":
      return list(value).map(safeSummary);
    case "connection":
      return safeConnection(value);
    case "options":
      return list(value).map(safeOption);
    case "admin":
      return list(value).map(safeAdmin);
    case "agentConnections":
      return safeAgentConnections(value);
    case "agentConnection":
      return safeAgentConnection(value);
    case "adminAgentConnection":
      return safeAdminAgentConnection(value);
    case "none":
      // 본문 없는 성공(204)이다. 원격이 무엇을 실어 보내도 옮기지 않는다.
      return null;
  }
}

function list(value: unknown): unknown[] {
  if (!Array.isArray(value)) throw new Error();
  return value;
}

function record(value: unknown): Record<string, unknown> {
  if (!value || typeof value !== "object" || Array.isArray(value))
    throw new Error();
  return value as Record<string, unknown>;
}

function text(value: unknown): string {
  if (typeof value !== "string") throw new Error();
  return value;
}

function nullableText(value: unknown): string | null {
  return value === null || value === undefined ? null : text(value);
}

function bool(value: unknown): boolean {
  if (typeof value !== "boolean") throw new Error();
  return value;
}

function connectorId(value: unknown): string {
  const id = text(value);
  if (!isConnectorId(id)) throw new Error();
  return id;
}

function status(value: unknown) {
  if (value !== "DISCONNECTED" && value !== "PENDING" && value !== "READY")
    throw new Error();
  return value;
}

function agentCode(value: unknown): string {
  const code = text(value);
  if (!AGENT_CODE_PATTERN.test(code)) throw new Error();
  return code;
}

function bindingStatus(value: unknown) {
  if (value !== "PENDING" && value !== "READY") throw new Error();
  return value;
}

function count(value: unknown): number {
  if (!Number.isSafeInteger(value) || (value as number) < 0) throw new Error();
  return value as number;
}

/** 연결이 붙은 에이전트 한 줄이다. */
function safeBindings(value: unknown) {
  return list(value).map((entry) => {
    const item = record(entry);
    return {
      agentCode: agentCode(item.agentCode),
      agentName: text(item.agentName),
      status: bindingStatus(item.status),
      restartRequired: bool(item.restartRequired),
      applyFailed: bool(item.applyFailed),
      removed: item.removed === true,
      skippedSkills: safeSkippedSkills(item.skippedSkills),
      installStalled: item.installStalled === true,
      preparing: item.preparing === true,
    };
  });
}

function stringMap(value: unknown): Record<string, string> {
  if (value === null || value === undefined) return {};
  const source = record(value);
  const result: Record<string, string> = {};
  for (const [key, entry] of Object.entries(source)) result[key] = text(entry);
  return result;
}

/** 링크 종류다. 모르는 값은 service 로 읽는다. */
function linkKind(value: unknown): "service" | "project" | "own" {
  return value === "project" || value === "own" ? value : "service";
}

/** 응답 계약의 칸만 복사해 비밀값이 추가된 원격 응답도 브라우저로 옮기지 않는다. */
function safeSummary(value: unknown) {
  const item = record(value);
  return {
    id: connectorId(item.id),
    title: text(item.title),
    description: text(item.description ?? ""),
    icon: connectorIconSrc(typeof item.icon === "string" ? item.icon : null),
    link: connectorAppearanceLinkHref(
      typeof item.link === "string" ? item.link : null,
    ),
    readmeUrl: connectorAppearanceLinkHref(
      typeof item.readmeUrl === "string" ? item.readmeUrl : null,
    ),
    linkKind: linkKind(item.linkKind),
    tier: item.tier === "stable" ? "stable" : "experimental",
    fields: list(item.fields).map(safeField),
    tools: safeTools(item.tools),
    myStatus: status(item.myStatus),
    available: bool(item.available),
    bindings: safeBindings(item.bindings),
    standardPlugin: item.standardPlugin === true,
    ownerBrowser: item.ownerBrowser === true,
    oauth: safeOAuth(item.oauth),
    companions: safeCompanions(item.companions),
    ...safeStartFields(item),
    ...safeRelease(item),
  };
}

/** 권유 항목의 계약 칸만 옮기고, 잘못된 항목은 연결 화면에서 뺀다. */
function safeCompanions(value: unknown): ConnectorCompanion[] {
  if (!Array.isArray(value)) return [];
  return value.flatMap((entry): ConnectorCompanion[] => {
    if (!entry || typeof entry !== "object") return [];
    const { id, title, reason, connected } = entry as Record<string, unknown>;
    if (
      typeof id !== "string" ||
      !isConnectorId(id) ||
      typeof title !== "string" ||
      typeof reason !== "string" ||
      typeof connected !== "boolean"
    )
      return [];
    return [{ id, title, reason, connected }];
  });
}

const TOOL_RISKS = [
  "READ",
  "SENSITIVE",
  "WRITE",
  "DESTRUCTIVE",
  "FINANCIAL",
  "PURCHASE",
];
const TOOL_APPROVALS = ["NONE", "REQUIRED", "ALWAYS"];

/** 도구 목록이 없거나 모양이 틀리면 빈 목록으로 두고, 값이 틀린 항목만 뺀다. */
function safeTools(value: unknown): ConnectorTool[] {
  if (!Array.isArray(value)) return [];
  return value.flatMap((entry): ConnectorTool[] => {
    if (!entry || typeof entry !== "object") return [];
    const item = entry as Record<string, unknown>;
    if (
      typeof item.name !== "string" ||
      typeof item.risk !== "string" ||
      !TOOL_RISKS.includes(item.risk) ||
      typeof item.approval !== "string" ||
      !TOOL_APPROVALS.includes(item.approval)
    )
      return [];
    return [
      {
        name: item.name,
        title: toolText(item.title),
        risk: item.risk as ToolRisk,
        approval: item.approval as ToolApproval,
        grant: item.grant === true,
        summary: toolText(item.summary),
        guarded: item.guarded === true,
      },
    ];
  });
}

/** 받은 도구 수다. 없거나 모양이 틀리면 null 로 두고 화면은 수를 보이지 않는다. */
function listedCount(value: unknown): number | null {
  return Number.isSafeInteger(value) && (value as number) >= 0
    ? (value as number)
    : null;
}

function undeclaredCount(value: unknown): number {
  return listedCount(value) ?? 0;
}

function safeField(value: unknown) {
  const item = record(value);
  const key = text(item.key);
  if (!isFieldKey(key)) throw new Error();
  return {
    key,
    label: text(item.label),
    description: nullableText(item.description),
    secret: bool(item.secret),
    required: bool(item.required),
    pattern: nullableText(item.pattern),
    hasOptions: bool(item.hasOptions),
    autoSelectSingle: bool(item.autoSelectSingle),
  };
}

function safeOption(value: unknown) {
  const item = record(value);
  return { value: text(item.value), label: text(item.label) };
}

function safeConnection(value: unknown) {
  const item = record(value);
  const checkedAt = nullableText(item.checkedAt);
  if (checkedAt !== null && !Number.isFinite(Date.parse(checkedAt)))
    throw new Error();
  const lastUsedAt = nullableText(item.lastUsedAt);
  if (lastUsedAt !== null && !Number.isFinite(Date.parse(lastUsedAt)))
    throw new Error();
  const secretPrefixes = stringMap(item.secretPrefixes);
  if (Object.values(secretPrefixes).some((prefix) => prefix.length > 4))
    throw new Error();
  return {
    connectorId: connectorId(item.connectorId),
    status: status(item.status),
    secretPrefixes,
    values: stringMap(item.values),
    checkedAt,
    lastUsedAt,
    bindings: safeBindings(item.bindings),
    undeclaredTools: undeclaredCount(item.undeclaredTools),
    listedTools: listedCount(item.listedTools),
    readOnlyTools: listedCount(item.readOnlyTools),
    ...safeConnectionExtras(item),
  };
}

function safeAdmin(value: unknown) {
  const item = record(value);
  if (!Number.isSafeInteger(item.userId) || (item.userId as number) <= 0)
    throw new Error();
  const since = nullableText(item.restartRequiredSince);
  if (since !== null && !Number.isFinite(Date.parse(since))) throw new Error();
  const waiting = nullableText(item.waitingSince ?? null);
  if (waiting !== null && !Number.isFinite(Date.parse(waiting)))
    throw new Error();
  return {
    connectorId: connectorId(item.connectorId),
    userId: item.userId as number,
    displayName: nullableText(item.displayName),
    agentCode: agentCode(item.agentCode),
    status: bindingStatus(item.status),
    restartRequired: bool(item.restartRequired),
    restartRequiredSince: since,
    undeclaredTools: undeclaredCount(item.undeclaredTools),
    applyFailed: bool(item.applyFailed),
    waitingSince: waiting,
    recheckable: bool(item.recheckable),
    installStalled: bool(item.installStalled),
    preparing: bool(item.preparing),
  };
}

function safeAgentConnections(value: unknown): Agent.AgentConnectionsList {
  const item = record(value);
  const blocked = nullableText(item.blockedReason);
  if (blocked !== null && !isAgentConnectionBlock(blocked)) throw new Error();
  return {
    connections: list(item.connections).map(safeAgentConnection),
    blockedReason: blocked,
  };
}

function safeAgentConnection(value: unknown): Agent.AgentConnectionView {
  const item = record(value);
  return {
    connectorId: connectorId(item.connectorId),
    title: text(item.title),
    connectionStatus: status(item.connectionStatus),
    bound: bool(item.bound),
    status:
      item.status === null || item.status === undefined
        ? null
        : bindingStatus(item.status),
    restartRequired: bool(item.restartRequired),
    applyFailed: bool(item.applyFailed),
    // 관리자 응답은 이 칸을 내지 않는다.
    removed: item.removed === true,
    toolCount: count(item.toolCount),
    skills: list(item.skills).map(text),
    skippedSkills: safeSkippedSkills(item.skippedSkills),
    installStalled: item.installStalled === true,
    preparing: item.preparing === true,
  };
}

/**
 * 관리자 다시 확인의 응답이다(계약 `AdminAgentConnectionResponse`). 빠진 스킬은 사용자 쪽 붙이기에만 있어 이 응답에는 칸이 없다.
 * 화면이 같은 모양을 쓰므로 빈 목록으로 채운다. 준비하는 중인지도 이 응답에는 없어, 아직 쓸 수 없는 줄을 멈췄다고 단정하지 않게 참으로 채운다.
 */
function safeAdminAgentConnection(value: unknown): Agent.AgentConnectionView {
  return safeAgentConnection({
    ...record(value),
    skippedSkills: [],
    preparing: true,
  });
}
