import type { components } from "@/lib/contracts/generated/control-plane";
import type { ContractFieldsCovered, SameValues } from "@/lib/contract-fields";
import { callConnectorApi } from "./connector-action.ts";
import {
  connectionCall,
  FIELD_KEY_PATTERN,
  type ConnectionStatus,
} from "../../packages/shared/src/lib/connection.ts";
import { oauthButtonOnly } from "../../packages/shared/src/lib/connection-oauth.ts";

/**
 * 연결 카드 API(`/api/chat/conversations/:id/handoffs/:handoffId/connection`)가 돌려주는 것이다. 플러그인 선언과 연결 상태만 있고 연결 값은 없다.
 * 계약은 `docs/features/browser/in-chat-login/design.md` 의 「PR5 연결 칸을 대화에서 받기」 가 갖는다.
 */
export type ConnectionCardField = {
  key: string;
  label: string;
  description: string;
  secret: boolean;
  required: boolean;
  pattern: string | null;
  /** 선택지 칸이다. 카드는 선택지 칸을 그리지 않고 연결 화면으로 보낸다 */
  options: boolean;
  /** 값을 만드는 화면의 `https://` 주소다 */
  guideUrl: string | null;
  guideText: string | null;
};

export type ConnectionCard = {
  connectorId: string;
  connectorTitle: string;
  status: ConnectionStatus;
  /** 카드가 뜬 뒤 값을 저장해 확인을 통과했다. 카드는 이 값이 참일 때만 닫는다 */
  saved: boolean;
  /** 카탈로그에 그 플러그인이 있다. 거짓이면 칸과 단추 없이 연결 화면으로 보낸다 */
  available: boolean;
  oauth: { provider: string; ready: boolean; fields: string[] } | null;
  fields: ConnectionCardField[];
  /** 맡길 수 있는 일의 예시 제목이다. 플러그인이 선언하지 않았으면 빈 목록이다 */
  examples: string[];
  /** 도구를 실행하는 방식이다. 카탈로그에 없거나 모르는 값이면 null 이다 */
  actionSummary: ConnectionActionSummary | null;
  /** 넣은 값의 사본이 에이전트 설정에도 남는다. 응답에 없으면 참으로 읽어 지키지 못할 약속을 보이지 않는다 */
  secretCopied: boolean;
};

const ACTION_SUMMARIES = [
  "READ_ONLY",
  "DIRECT",
  "APPROVED_ONLY",
  "MIXED",
  "UNDECLARED",
] as const;

/** 플러그인의 도구를 실행하는 방식이다. 값의 뜻은 `docs/features/connectors/connection-explain/spec.md` 가 갖는다. */
export type ConnectionActionSummary = (typeof ACTION_SUMMARIES)[number];

const STATUSES: readonly ConnectionStatus[] = [
  "DISCONNECTED",
  "PENDING",
  "READY",
];

function record(value: unknown): Record<string, unknown> | null {
  return value && typeof value === "object" && !Array.isArray(value)
    ? (value as Record<string, unknown>)
    : null;
}

function text(value: unknown): string | null {
  return typeof value === "string" ? value : null;
}

/** 만드는 방법 주소는 `https://` 만 받는다. 아니면 링크를 그리지 않는다. */
function httpsUrl(value: unknown): string | null {
  if (typeof value !== "string") return null;
  try {
    const url = new URL(value);
    return url.protocol === "https:" && !url.username && !url.password
      ? url.toString()
      : null;
  } catch {
    return null;
  }
}

function field(value: unknown): ConnectionCardField | null {
  const row = record(value);
  if (!row) return null;
  const key = text(row.key);
  const label = text(row.label);
  if (
    !key ||
    !FIELD_KEY_PATTERN.test(key) ||
    !label ||
    typeof row.secret !== "boolean" ||
    typeof row.required !== "boolean"
  )
    return null;
  const guideUrl = httpsUrl(row.guideUrl);
  const guideText = text(row.guideText);
  return {
    key,
    label,
    description: text(row.description) ?? "",
    secret: row.secret,
    required: row.required,
    pattern: text(row.pattern),
    options: row.options === true,
    guideUrl,
    guideText: guideUrl ? guideText : null,
  };
}

/** 응답을 계약대로 읽는다. 모양이 틀리면 null 이다. 틀린 칸 하나가 있으면 칸을 믿지 않고 null 이다. */
export function safeConnectionCard(value: unknown): ConnectionCard | null {
  const row = record(value);
  if (!row) return null;
  const connectorId = text(row.connectorId);
  const connectorTitle = text(row.connectorTitle);
  const status = text(row.status) as ConnectionStatus | null;
  if (
    !connectorId ||
    !connectorTitle ||
    !status ||
    !STATUSES.includes(status) ||
    typeof row.saved !== "boolean" ||
    typeof row.available !== "boolean" ||
    !Array.isArray(row.fields)
  )
    return null;
  const fields = row.fields.map(field);
  if (fields.some((item) => item === null)) return null;
  const oauthRow = record(row.oauth);
  // 적힌 칸이 모두 틀려 비게 된 목록을 단추로만 연결하는 선언(빈 목록)으로 읽지 않는다.
  const oauth =
    oauthRow &&
    typeof oauthRow.provider === "string" &&
    typeof oauthRow.ready === "boolean" &&
    Array.isArray(oauthRow.fields) &&
    (oauthRow.fields.length === 0 ||
      oauthRow.fields.some((key) => typeof key === "string"))
      ? {
          provider: oauthRow.provider,
          ready: oauthRow.ready,
          fields: oauthRow.fields.filter(
            (key): key is string => typeof key === "string",
          ),
        }
      : null;
  return {
    connectorId,
    connectorTitle,
    status,
    saved: row.saved,
    available: row.available,
    oauth,
    fields: fields as ConnectionCardField[],
    examples: Array.isArray(row.examples)
      ? row.examples.filter(
          (title): title is string =>
            typeof title === "string" && title.trim() !== "",
        )
      : [],
    actionSummary:
      ACTION_SUMMARIES.find((value) => value === row.actionSummary) ?? null,
    secretCopied: row.secretCopied !== false,
  };
}

/** 카드가 칸으로 받을 수 있는가. 선택지 칸이 있거나 칸이 없으면 연결 화면으로 보낸다. 단추로만 연결하면 받지 않는다. */
export function cardTakesFields(card: ConnectionCard): boolean {
  return (
    card.available &&
    !oauthButtonOnly(card.oauth) &&
    card.fields.length > 0 &&
    card.fields.every((item) => !item.options)
  );
}

/** 단추로만 연결하는데 관리자가 앱을 설정하지 않아 지금 연결할 길이 없는가. */
export function cardNeedsSetup(card: ConnectionCard): boolean {
  return card.available && oauthButtonOnly(card.oauth) && !cardUsesButton(card);
}

/** 칸도 단추 연결도 없는 플러그인인가. 카드의 「연결하기」 가 확인 도구를 돌려 로그인이 필요하면 로그인 카드로 이어 간다. */
export function cardStartsCheck(card: ConnectionCard): boolean {
  return (
    card.available && card.fields.length === 0 && !oauthButtonOnly(card.oauth)
  );
}

/** 단추 연결만 보일 것인가. 관리자가 앱 값을 넣어 단추를 쓸 수 있을 때다(스펙 DECISION45). */
export function cardUsesButton(card: ConnectionCard): boolean {
  return card.available && card.oauth?.ready === true;
}

/** 연결 카드의 지금 내용을 읽는다. */
export const readConnectionCard = (conversationId: string, handoffId: string) =>
  callConnectorApi<ConnectionCard>(
    `/api/chat/conversations/${conversationId}/handoffs/${handoffId}/connection`,
  );

/** 칸이 없는 플러그인의 「연결하기」 다. `LOGIN` 이면 카드가 로그인 카드로 바뀐 것이다. */
export const startConnection = (conversationId: string, handoffId: string) =>
  connectionCall<S["ConnectionStartView"]>(
    `/api/chat/conversations/${conversationId}/handoffs/${handoffId}/connection/start`,
    { method: "POST" },
  );

type S = components["schemas"];

/** 위 화면 타입이 계약의 연결 카드 칸을 모두 받는지 타입 검사가 본다 */
export const CONNECTION_CARD_CONTRACT_FIELDS: [
  ContractFieldsCovered<S["ConnectionCardView"], ConnectionCard>,
  ContractFieldsCovered<S["Field"], ConnectionCardField>,
  SameValues<
    NonNullable<S["ConnectionActionSummary"]>,
    ConnectionActionSummary
  >,
] = [{}, {}, true];
