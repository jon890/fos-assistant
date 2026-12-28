import { safeBrowserLogin } from "./connection-browser-login.ts";
import type { components } from "../../build/contracts/control-plane.ts";
import {
  CONNECTOR_ID_PATTERN,
  FIELD_KEY_PATTERN,
  connectionCall,
  connectionErrorMessage,
  connectorLinkHref,
  type ConnectionAttachment,
} from "./connection.ts";
import { safeScheduledTasks } from "./connection-scheduled-tasks.ts";

/**
 * 단추 연결(OAuth) 선언이다. `ready` 면 관리자가 앱을 설정해 단추를 쓸 수 있다.
 * `fields` 는 단추가 대신 채우는 칸의 key 이고 「직접 입력」 아래 접어 둔다. 비어 있으면 단추로만 연결한다.
 */
export type ConnectorOAuth = components["schemas"]["ConnectorOAuthSummaryView"];

/** 연결 방식이다. */
export type ConnectionAuth = components["schemas"]["AuthView"];

/** 단추 연결을 해제할 때 서비스 쪽 허락을 취소한 결과다. 해제 응답에만 있다. */
export type ConnectionOAuthRevoke = components["schemas"]["OAuthRevokeView"];

export const OAUTH_OUTCOMES = [
  "CONNECTED",
  "REAUTHORIZE",
  "DENIED",
  "INVALID_STATE",
  "SCOPE_DENIED",
  "APP_REJECTED",
  "VERIFY_FAILED",
  "SUPERSEDED",
  "UNAVAILABLE",
] as const;

export type OAuthOutcome = (typeof OAUTH_OUTCOMES)[number];

/** 서비스 화면에서 돌아온 결과다. `connectorId` 는 상태 값을 믿을 수 없으면 null 이다. */
export type OAuthCompletion = {
  outcome: OAuthOutcome;
  connectorId: string | null;
  /** `REAUTHORIZE` 일 때 한 번 더 보낼 로그인 주소다. */
  authorizeUrl: string | null;
  /** `VERIFY_FAILED` 일 때 확인 도구의 오류 코드다. */
  reason: string | null;
};

/** 돌아온 결과를 연결 화면에 넘길 때 쓰는 주소 검색어다. */
export const OAUTH_RESULT_PARAM = "oauth";
export const OAUTH_REASON_PARAM = "reason";

const PROVIDER_NAMES: Record<string, string> = {
  github: "GitHub",
  google: "Google",
  // 드라이브와 시트가 쓰는 전용 Google 앱이다. 사용자에게는 같은 Google 이다.
  "google-agent": "Google",
};

const PROVIDER_PATTERN = /^[a-z][a-z0-9-]{0,31}$/;
const REASON_PATTERN = /^[A-Z][A-Z0-9_]{0,63}$/;

/** 화면에 보일 서비스 이름이다. 모르는 제공자는 이름을 그대로 쓴다. */
export function providerName(provider: string | null | undefined): string {
  if (!provider) return "서비스";
  return Object.hasOwn(PROVIDER_NAMES, provider)
    ? PROVIDER_NAMES[provider]
    : provider;
}

/** 단추로만 연결하는 플러그인인가. 단추가 대신할 칸이 없어 값을 직접 넣어 연결할 수 없다. */
export function oauthButtonOnly(
  oauth: { fields: readonly string[] } | null | undefined,
): boolean {
  return oauth?.fields.length === 0;
}

/** 단추로만 연결하는데 관리자가 앱을 설정하지 않았을 때의 안내다. */
export function oauthSetupMessage(provider: string | null | undefined): string {
  return `관리자가 아직 ${providerName(provider)} 연결을 설정하지 않았어요. 관리자에게 부탁해 주세요.`;
}

type ButtonDeclaration = { provider: string; fields: readonly string[] };

/**
 * 단추 연결의 시작이나 확인이 실패한 까닭이다.
 * 단추로만 연결하면 넣은 값이 없으므로, 값을 말하는 공통 문구 대신 할 수 있는 일을 알린다.
 */
export function oauthFailureMessage(
  oauth: ButtonDeclaration | null | undefined,
  failure: { code: string; message: string },
): string {
  if (!oauthButtonOnly(oauth)) return failure.message;
  switch (failure.code) {
    case "CONNECTOR_OAUTH_NOT_CONFIGURED":
      return oauthSetupMessage(oauth?.provider);
    case "CONNECTOR_NOT_CONNECTED":
    case "CONNECTOR_CREDENTIAL_REJECTED":
      return "다시 연결해 주세요.";
    case "CONNECTOR_FORBIDDEN":
      return "이 계정의 권한으로는 쓸 수 없어요.";
    default:
      return failure.message;
  }
}

export function isOAuthOutcome(value: unknown): value is OAuthOutcome {
  return (
    typeof value === "string" &&
    (OAUTH_OUTCOMES as readonly string[]).includes(value)
  );
}

export function isOAuthReason(value: unknown): value is string {
  return typeof value === "string" && REASON_PATTERN.test(value);
}

/** 돌아온 결과를 연결 화면에 보일 까닭으로 바꾼다. 성공은 null 이다. 부르는 쪽이 플러그인 선언을 모르면 `oauth` 에 null 을 준다. */
export function oauthOutcomeMessage(
  outcome: OAuthOutcome,
  reason: string | null,
  oauth: ButtonDeclaration | null,
): string | null {
  switch (outcome) {
    case "CONNECTED":
    case "REAUTHORIZE":
      return null;
    case "DENIED":
      return "연결하지 않았어요. 서비스 화면에서 허락하지 않았거나 창을 닫았어요.";
    case "INVALID_STATE":
      return "연결 요청이 만료됐거나 이 계정에서 시작한 요청이 아니에요.";
    case "SCOPE_DENIED":
      return "요청한 권한을 모두 허락해야 연결돼요.";
    case "APP_REJECTED":
      return "관리자 설정 문제로 연결하지 못했어요.";
    case "VERIFY_FAILED":
      return `연결을 확인하지 못했어요. ${oauthFailureMessage(oauth, { code: reason ?? "", message: connectionErrorMessage(reason ?? "") })}`;
    case "SUPERSEDED":
      return "나중에 시작한 연결이 있어 이 연결은 쓰지 않았어요.";
    case "UNAVAILABLE":
      return "서비스에 닿지 못했어요. 잠시 뒤 다시 해 주세요.";
  }
}

/** 단추 연결을 시작한다. 받은 로그인 주소로 이 창을 보낸다. */
export const startOAuth = (id: string, values: Record<string, string>) =>
  connectionCall<{ authorizeUrl: string }>(
    `/api/connections/${id}/oauth/start`,
    { method: "POST", body: { values } },
  );

/** 서비스 화면에서 돌아온 주소의 검색어를 넘긴다. */
export const completeOAuth = (query: {
  state: string | null;
  code: string | null;
  error: string | null;
  setupAction: string | null;
}) =>
  connectionCall<OAuthCompletion>("/api/connections/oauth/complete", {
    method: "POST",
    body: query,
  });

const START_KEY = "connector-oauth-start";
/** 서비스 화면에 다녀오는 시간보다 길게 잡는다. Control Plane 의 상태 값은 10분 뒤 만료된다. */
const START_TTL_MS = 15 * 60 * 1000;

type StartMemo = {
  id: string;
  values: Record<string, string>;
  at: number;
};

/**
 * 단추로 서비스 화면에 가기 전에 이 탭에만 비밀 아닌 입력값을 둔다.
 * 돌아온 화면이 「다시 시도」 할 칸 값을 되살린다. 비밀 칸은 두지 않는다.
 */
export function rememberOAuthStart(
  id: string,
  values: Record<string, string>,
): void {
  try {
    const memo: StartMemo = { id, values, at: Date.now() };
    window.sessionStorage.setItem(START_KEY, JSON.stringify(memo));
  } catch {
    // 저장소를 쓸 수 없는 브라우저는 되살리지 않을 뿐이다.
  }
}

/** 같은 플러그인으로 시작한 지 15분 안의 기억이다. 모양이 틀리면 null 이다. */
export function recallOAuthStart(
  id: string,
): { values: Record<string, string> } | null {
  try {
    const memo = object(
      JSON.parse(window.sessionStorage.getItem(START_KEY) ?? "null"),
    );
    if (
      !memo ||
      memo.id !== id ||
      typeof memo.at !== "number" ||
      Date.now() - memo.at > START_TTL_MS
    )
      return null;
    const values: Record<string, string> = {};
    for (const [key, value] of Object.entries(object(memo.values) ?? {}))
      if (FIELD_KEY_PATTERN.test(key) && typeof value === "string")
        values[key] = value;
    return { values };
  } catch {
    return null;
  }
}

const CARD_KEY = "connector-oauth-card";

/** 대화의 연결 카드가 연 새 창이 결과를 알리는 채널 이름이다. */
export const CARD_OAUTH_CHANNEL = "connector-oauth-card";

/**
 * 돌아오는 화면이 카드에 알리는 결과다. 플러그인 번호와 결과만 담고 서비스가 준 `code`, `state` 는 담지 않는다
 * (`docs/features/browser/in-chat-login/design.md` 의 「PR5 연결 칸을 대화에서 받기」).
 */
export type CardOAuthResult = {
  connectorId: string;
  outcome: OAuthOutcome;
  reason: string | null;
};

/**
 * 대화의 연결 카드가 새 창으로 단추 연결을 시작했다는 기억이다. 창이 서로 다른 탭이라 세션 저장소가 아니라 이 기기의 저장소에 둔다.
 * 새 창을 연 때만 남긴다. 지금 창으로 갔으면 돌아오는 화면이 지금처럼 연결 화면으로 간다.
 */
export function rememberCardOAuth(id: string): void {
  try {
    window.localStorage.setItem(
      CARD_KEY,
      JSON.stringify({ id, at: Date.now() }),
    );
  } catch {
    // 저장소를 쓸 수 없으면 돌아오는 화면이 연결 화면으로 간다. 카드는 창이 다시 보일 때 상태를 다시 읽는다.
  }
}

/** 그 플러그인을 카드에서 15분 안에 시작했으면 참이고 기억을 지운다. */
export function takeCardOAuth(id: string): boolean {
  try {
    const memo = object(
      JSON.parse(window.localStorage.getItem(CARD_KEY) ?? "null"),
    );
    if (!memo || memo.id !== id) return false;
    window.localStorage.removeItem(CARD_KEY);
    return typeof memo.at === "number" && Date.now() - memo.at <= START_TTL_MS;
  } catch {
    return false;
  }
}

/** 카드에 결과를 알린다. 채널을 쓸 수 없는 브라우저면 거짓이다. */
export function announceCardOAuth(result: CardOAuthResult): boolean {
  if (typeof BroadcastChannel === "undefined") return false;
  try {
    const channel = new BroadcastChannel(CARD_OAUTH_CHANNEL);
    channel.postMessage(result);
    channel.close();
    return true;
  } catch {
    return false;
  }
}

/** 받은 알림을 읽는다. 모양이 틀리면 null 이다. */
export function safeCardOAuthResult(value: unknown): CardOAuthResult | null {
  const row = object(value);
  if (
    !row ||
    typeof row.connectorId !== "string" ||
    !CONNECTOR_ID_PATTERN.test(row.connectorId) ||
    !isOAuthOutcome(row.outcome)
  )
    return null;
  return {
    connectorId: row.connectorId,
    outcome: row.outcome,
    reason: isOAuthReason(row.reason) ? row.reason : null,
  };
}

// 아래는 서버 라우트가 Control Plane 응답에서 계약의 칸만 옮길 때 쓴다.

function object(value: unknown): Record<string, unknown> | null {
  return value && typeof value === "object" && !Array.isArray(value)
    ? (value as Record<string, unknown>)
    : null;
}

function link(value: unknown): string | null {
  return connectorLinkHref(typeof value === "string" ? value : null);
}

/**
 * 카탈로그의 `oauth` 다. 모양이 틀리면 단추 없이 입력 칸만 보이도록 null 로 둔다.
 * 빈 `fields` 는 단추로만 연결하는 선언이다. 적힌 칸이 모두 틀려 비게 된 것은 틀린 모양으로 본다.
 */
export function safeOAuth(value: unknown): ConnectorOAuth | null {
  const item = object(value);
  if (
    !item ||
    typeof item.provider !== "string" ||
    !PROVIDER_PATTERN.test(item.provider) ||
    !Array.isArray(item.fields)
  )
    return null;
  const fields = item.fields.filter(
    (key): key is string =>
      typeof key === "string" && FIELD_KEY_PATTERN.test(key),
  );
  if (fields.length === 0 && item.fields.length > 0) return null;
  return {
    provider: item.provider,
    ready: item.ready === true,
    fields,
    settingsUrl: link(item.settingsUrl),
    installSettingsUrl: link(item.installSettingsUrl),
  };
}

/**
 * 연결의 `auth` 다. 모양이 틀리면 직접 입력으로 읽는다.
 * 직접 입력 연결도 값을 옮기지 못하면 다시 연결 필요가 된다(docs/features/platform/user-secret-store/design.md).
 */
export function safeAuth(value: unknown): ConnectionAuth {
  const item = object(value);
  if (
    item?.method !== "oauth" ||
    typeof item.provider !== "string" ||
    !PROVIDER_PATTERN.test(item.provider)
  )
    return {
      method: "manual",
      provider: null,
      reconnectRequired:
        item?.method === "manual" && item.reconnectRequired === true,
    };
  return {
    method: "oauth",
    provider: item.provider,
    reconnectRequired: item.reconnectRequired === true,
  };
}

export function safeRevoke(value: unknown): ConnectionOAuthRevoke | null {
  const item = object(value);
  if (!item || (item.status !== "revoked" && item.status !== "failed"))
    return null;
  return {
    status: item.status,
    settingsUrl: link(item.settingsUrl),
    installSettingsUrl: link(item.installSettingsUrl),
    // 계약에서 선택 칸이다. 참이 아니면 지금 안내를 보인다.
    sharedApp: item.sharedApp === true,
  };
}

/** 시작 응답이다. 로그인 주소가 `https://` 가 아니면 쓰지 않는다. */
export function safeStart(value: unknown): { authorizeUrl: string } {
  const authorizeUrl = link(object(value)?.authorizeUrl);
  if (!authorizeUrl) throw new Error();
  return { authorizeUrl };
}

export function safeCompletion(value: unknown): OAuthCompletion {
  const item = object(value);
  if (!item || !isOAuthOutcome(item.outcome)) throw new Error();
  const connectorId =
    typeof item.connectorId === "string" &&
    CONNECTOR_ID_PATTERN.test(item.connectorId)
      ? item.connectorId
      : null;
  const authorizeUrl = link(item.authorizeUrl);
  if (item.outcome === "REAUTHORIZE" && !authorizeUrl) throw new Error();
  return {
    outcome: item.outcome,
    connectorId,
    authorizeUrl,
    reason: isOAuthReason(item.reason) ? item.reason : null,
  };
}

const ATTACHMENT_STATUSES = ["ATTACHED", "FAILED"] as const;
const ATTACHMENT_REASON = /^[A-Z][A-Z0-9_]{0,63}$/;

/** 연결 뒤 에이전트에 붙인 결과다. 없거나 모양이 틀리면 null 로 두어 화면이 바인딩으로 안내를 정하게 한다. */
function safeAttachment(value: unknown): ConnectionAttachment | null {
  if (value === null || typeof value !== "object" || Array.isArray(value))
    return null;
  const item = value as Record<string, unknown>;
  const status = ATTACHMENT_STATUSES.find((name) => name === item.status);
  if (!status) return null;
  return {
    status,
    reason:
      typeof item.reason === "string" && ATTACHMENT_REASON.test(item.reason)
        ? item.reason
        : null,
  };
}

/** 연결 응답의 연결 방식, 허락 취소 결과, 붙이기 결과, 정기 작업 상태 칸이다. 서버 라우트가 연결 응답을 옮길 때 쓴다. */
export function safeConnectionExtras(item: Record<string, unknown>) {
  return {
    auth: safeAuth(item.auth),
    oauthRevoke: safeRevoke(item.oauthRevoke),
    browserLogin: safeBrowserLogin(item.browserLogin),
    attachment: safeAttachment(item.attachment),
    scheduledTasks: safeScheduledTasks(item.scheduledTasks),
    secretCopied: item.secretCopied !== false,
  };
}
