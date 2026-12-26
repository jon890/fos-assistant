import type { components } from "@/lib/contracts/generated/control-plane";
import type { ContractFieldsCovered, SameValues } from "@/lib/contract-fields";
import { HANDOFF_TAB_PATTERN } from "./handoff.ts";

/**
 * 간편인증 카드의 칸 API(`/api/chat/conversations/:id/handoffs/:handoffId/simple-auth`)가 돌려주는 상태다. 값은 없다. 앱 이름과 칸 이름표,
 * 선택지는 Control Plane 이 화면에서 읽은 글이다. 계약은 `docs/features/connectors/chat-service-connection/design.md` 의 「PR8 간편인증 카드」 가 갖는다.
 */
export const SIMPLE_AUTH_STEPS = [
  "FORM",
  "APPROVAL",
  "DONE",
  "EXPIRED",
  "SCREEN",
] as const;
export type SimpleAuthStep = (typeof SIMPLE_AUTH_STEPS)[number];

/** 요청 본문의 칸 이름이다. `rrn_back` 은 주민등록번호 뒷자리라 비밀번호 칸처럼 가린다. */
export const SIMPLE_AUTH_FIELD_KINDS = [
  "name",
  "birth",
  "gender_digit",
  "rrn_back",
  "phone",
  "carrier",
] as const;
export type SimpleAuthFieldKind = (typeof SIMPLE_AUTH_FIELD_KINDS)[number];

export const SIMPLE_AUTH_NOTICES = [
  "saved",
  "save_unavailable",
  "expired",
  "unsure",
  "refused",
] as const;
export type SimpleAuthNotice = (typeof SIMPLE_AUTH_NOTICES)[number];

export type SimpleAuthApp = { id: string; name: string };

export type SimpleAuthField = {
  kind: SimpleAuthFieldKind;
  label: string;
  secret: boolean;
  options: string[];
  /** 이 칸에 넣은 값을 저장하는가. 카드의 `saving` 이 거짓이면 뜻이 없다. */
  saving: boolean;
  /** 저장하는 칸이라도 고르면 이번에만 쓰는 선택지다. */
  onceOptions: string[];
};

export type SimpleAuthCardState = {
  site: string;
  siteName: string;
  step: SimpleAuthStep;
  apps: SimpleAuthApp[];
  fields: SimpleAuthField[];
  app: string | null;
  saved: boolean;
  /** 이 카드에 넣은 값을 마친 뒤 저장하는가. FORM 에서만 뜻이 있다. */
  saving: boolean;
  notice: SimpleAuthNotice | null;
  /** 결제 창에 넣을 본인 정보를 받아 저장만 하는 카드인가. 인증을 요청하지 않는다. */
  savesOnly: boolean;
  tab: string | null;
};

/** 카드가 보내는 값이다. 카드가 물은 칸과 고른 앱만 담는다. 빈 객체면 저장한 본인 정보로만 요청한다. */
export type SimpleAuthValues = Partial<
  Record<SimpleAuthFieldKind | "app", string>
>;

/** 서버가 받는 본문의 상한(바이트)이다. 칸마다 120 바이트까지라 일곱 칸과 이름을 넉넉히 덮는다. */
export const SIMPLE_AUTH_BODY_LIMIT = 4096;

/** 화면 글 하나의 상한이다. 넘는 응답은 모양이 틀린 것으로 본다. */
const TEXT_LIMIT = 200;

function text(value: unknown): value is string {
  return typeof value === "string" && value.length <= TEXT_LIMIT;
}

function safeApp(value: unknown): SimpleAuthApp | null {
  if (typeof value !== "object" || value === null) return null;
  const row = value as Record<string, unknown>;
  return text(row.id) && row.id !== "" && text(row.name)
    ? { id: row.id, name: row.name }
    : null;
}

function safeField(value: unknown): SimpleAuthField | null {
  if (typeof value !== "object" || value === null) return null;
  const row = value as Record<string, unknown>;
  const { options, onceOptions } = row;
  if (
    !SIMPLE_AUTH_FIELD_KINDS.includes(row.kind as SimpleAuthFieldKind) ||
    !text(row.label) ||
    typeof row.secret !== "boolean" ||
    !Array.isArray(options) ||
    !options.every(text) ||
    typeof row.saving !== "boolean" ||
    !Array.isArray(onceOptions) ||
    !onceOptions.every(text)
  )
    return null;
  // 주민등록번호 뒷자리는 서버가 무엇을 보내든 가린다(스펙 REQ16)
  const kind = row.kind as SimpleAuthFieldKind;
  return {
    kind,
    label: row.label,
    secret: row.secret || kind === "rrn_back",
    options: [...(options as string[])],
    saving: row.saving,
    onceOptions: [...(onceOptions as string[])],
  };
}

/** 응답을 계약대로 읽는다. 모양이 틀리면 null 이다. */
export function safeSimpleAuthCardState(
  value: unknown,
): SimpleAuthCardState | null {
  if (typeof value !== "object" || value === null) return null;
  const row = value as Record<string, unknown>;
  const notice = row.notice ?? null;
  const app = row.app ?? null;
  const tab = row.tab ?? null;
  if (
    !text(row.site) ||
    !text(row.siteName) ||
    !SIMPLE_AUTH_STEPS.includes(row.step as SimpleAuthStep) ||
    !Array.isArray(row.apps) ||
    !Array.isArray(row.fields) ||
    typeof row.saved !== "boolean" ||
    typeof row.saving !== "boolean" ||
    (app !== null && !text(app)) ||
    (notice !== null &&
      !SIMPLE_AUTH_NOTICES.includes(notice as SimpleAuthNotice)) ||
    (tab !== null &&
      (typeof tab !== "string" || !HANDOFF_TAB_PATTERN.test(tab)))
  )
    return null;
  const apps = row.apps.map(safeApp);
  const fields = row.fields.map(safeField);
  if (apps.includes(null) || fields.includes(null)) return null;
  return {
    site: row.site,
    siteName: row.siteName,
    step: row.step as SimpleAuthStep,
    apps: apps as SimpleAuthApp[],
    fields: fields as SimpleAuthField[],
    app: app as string | null,
    saved: row.saved,
    saving: row.saving,
    notice: notice as SimpleAuthNotice | null,
    savesOnly: row.savesOnly === true,
    tab: tab as string | null,
  };
}

/** 칸 이름표가 비었을 때 쓸 이름이다. */
const FIELD_NAMES: Record<SimpleAuthFieldKind, string> = {
  name: "이름",
  birth: "생년월일",
  gender_digit: "주민등록번호 뒷자리 첫 숫자",
  rrn_back: "주민등록번호 뒷자리",
  phone: "휴대폰 번호",
  carrier: "통신사",
};

/** 칸 이름이다. 화면의 이름표가 있으면 그것을 쓴다. */
export function simpleAuthFieldName(field: SimpleAuthField): string {
  return field.label.trim() || FIELD_NAMES[field.kind];
}

/** 「○○ 앱」 이다. 화면 글이 이미 「앱」 으로 끝나면 붙이지 않는다. */
export function simpleAuthAppName(app: string | null): string {
  const name = app?.trim() ?? "";
  if (!name) return "인증";
  return /앱$/.test(name) ? name.replace(/\s*앱$/, "") : name;
}

/** 승인 기다림의 안내다. 예: 「휴대폰의 ○○ 앱에서 승인해 주세요」. */
export function simpleAuthApprovalText(app: string | null): string {
  return `휴대폰의 ${simpleAuthAppName(app)} 앱에서 승인해 주세요`;
}

/** 카드 한 줄의 제목과 설명이다. */
export type SimpleAuthLineText = { title: string; sub: string };

/** 승인 기다림의 한 줄이다. 요청이 갔는지 모르면(`unsure`) 승인만 하면 된다고 하지 않는다. */
export function simpleAuthApprovalLine(
  state: SimpleAuthCardState,
): SimpleAuthLineText {
  if (state.notice === "unsure")
    return {
      title: "인증 요청이 갔는지 확인하지 못했어요",
      sub: "휴대폰에 인증 요청이 왔으면 승인해 주세요. 카드가 화면을 계속 확인해요.",
    };
  return {
    title: simpleAuthApprovalText(state.app),
    sub: "승인하면 카드가 닫히고 맡긴 일을 이어서 해요.",
  };
}

/** 끝난 카드의 한 줄이다. 요청이 갔는지 몰랐으면 화면이 넘어간 것만 알므로 마쳤다고 하지 않는다. 저장만 하는 카드는 인증을 요청하지 않았으므로 저장했다고만 한다. */
export function simpleAuthDoneLine(
  state: SimpleAuthCardState,
  name: string,
): SimpleAuthLineText {
  if (state.savesOnly)
    return {
      title: "본인 정보를 저장했어요",
      sub: "결제 창에 넣을 정보예요. 이어서 결제를 진행해요.",
    };
  if (state.notice === "unsure")
    return {
      title: `${name} 화면이 바뀌었어요`,
      sub: "간편인증이 끝났는지 비서가 화면을 보고 확인해요.",
    };
  if (state.notice === "refused")
    return {
      title: `${name} 인증 요청이 나가지 않았어요`,
      sub: "사이트가 요청을 받지 않았어요. 비서가 까닭을 확인하고 이어서 해요.",
    };
  return { title: `${name} 간편인증을 마쳤어요`, sub: doneText(state) };
}

function doneText(state: SimpleAuthCardState): string {
  if (state.notice === "saved")
    return "본인 정보를 저장했어요. 다음부터 어느 사이트에서든 다시 써요.";
  if (state.notice === "save_unavailable")
    return "간편인증을 마쳤어요. 지금은 본인 정보를 저장할 수 없어요.";
  return "간편인증을 마쳤어요.";
}

/** 저장만 하는 카드인데 지금 저장할 수 없는가. 값을 보내도 서버가 거절하므로 보내지 않고, 저장을 켠 뒤 다시 확인하게 한다. */
export function simpleAuthSaveBlocked(state: SimpleAuthCardState): boolean {
  return state.savesOnly && !state.saving;
}

const SAVE_BLOCKED_TEXT =
  "지금은 본인 정보를 저장할 수 없어요. 내 프로필에서 본인 정보 저장이 켜져 있는지 확인한 뒤 다시 해 주세요.";

/**
 * 넣은 값을 저장하는지 알리는 글이다. 저장하지 않는데 저장한다고 하지 않는다(스펙 REQ16, REQ17). 무엇을 저장하는지는 서버가 정하고 여기서는 고른 선택지만
 * 견준다.
 */
export function simpleAuthKeepText(
  state: SimpleAuthCardState,
  values: SimpleAuthValues,
): string {
  if (simpleAuthSaveBlocked(state)) return SAVE_BLOCKED_TEXT;
  const once = state.fields.filter(
    (field) =>
      !field.saving || field.onceOptions.includes(values[field.kind] ?? ""),
  );
  if (
    !state.saving ||
    (state.apps.length === 0 && once.length === state.fields.length)
  )
    return "넣은 정보는 이번 인증에만 쓰고 저장하지 않아요.";
  const lines = [
    "넣은 정보는 암호화해 저장하고, 어느 사이트의 본인 확인에든 다시 써요. 내 프로필에서 끄거나 지울 수 있어요.",
  ];
  if (once.some(({ kind }) => kind === "rrn_back"))
    lines.push("주민등록번호 뒷자리는 저장하지 않아요.");
  if (once.some(({ kind }) => kind === "carrier"))
    lines.push("이 화면에서 고른 통신사는 이번에만 써요.");
  return lines.join(" ");
}

/** 승인 기다림이 끝난 카드의 안내다. */
export function simpleAuthExpiredText(state: SimpleAuthCardState): string {
  return state.notice === "unsure"
    ? "인증 요청이 갔는지 확인하지 못했어요. 휴대폰을 먼저 확인하고, 온 요청이 없으면 다시 부탁해 주세요."
    : "승인을 받지 못했어요. 다시 부탁해 주세요.";
}

/** 브라우저에 그대로 넘기는 오류 코드와 그 문구다. 그 밖의 코드는 `INTERNAL_ERROR` 다. */
const SIMPLE_AUTH_ERROR_MESSAGES: Record<string, string> = {
  BROWSER_LOGIN_BUSY: "인증 화면을 준비하는 중이에요. 잠시 뒤 다시 해 주세요.",
  BROWSER_HUMAN_HELD:
    "다른 카드에서 화면을 직접 쓰는 중이에요. 그 카드를 마친 뒤 다시 해 주세요.",
  CONVERSATION_NOT_FOUND: "이 간편인증 카드는 이미 닫혔어요.",
  VALIDATION_FAILED: "넣은 값을 다시 확인해 주세요.",
  MEMORY_ENCRYPTION_UNAVAILABLE: SAVE_BLOCKED_TEXT,
  INTERNAL_ERROR: "간편인증을 요청하지 못했어요. 잠시 뒤 다시 해 주세요.",
};

export function simpleAuthErrorMessage(code: string): string {
  return (
    SIMPLE_AUTH_ERROR_MESSAGES[code] ??
    SIMPLE_AUTH_ERROR_MESSAGES.INTERNAL_ERROR
  );
}

export type SimpleAuthCallResult =
  | { ok: true; state: SimpleAuthCardState }
  | { ok: false; code: string; message: string };

/** 간편인증 카드의 상태를 읽거나(`values` 없음) 값을 보내 인증을 요청한다. */
export async function callSimpleAuthCard(
  conversationId: string,
  handoffId: string,
  values?: SimpleAuthValues,
): Promise<SimpleAuthCallResult> {
  const url = `/api/chat/conversations/${conversationId}/handoffs/${handoffId}/simple-auth`;
  const init: RequestInit =
    values === undefined
      ? { cache: "no-store" }
      : {
          method: "POST",
          headers: { "Content-Type": "application/json" },
          body: JSON.stringify(values),
          cache: "no-store",
        };
  try {
    const response = await fetch(url, init);
    const body: unknown = await response.json().catch(() => null);
    const state = response.ok ? safeSimpleAuthCardState(body) : null;
    if (state) return { ok: true, state };
    const code =
      typeof body === "object" && body !== null && "code" in body
        ? String((body as { code: unknown }).code)
        : "INTERNAL_ERROR";
    return { ok: false, code, message: simpleAuthErrorMessage(code) };
  } catch {
    return {
      ok: false,
      code: "INTERNAL_ERROR",
      message: simpleAuthErrorMessage("INTERNAL_ERROR"),
    };
  }
}

type S = components["schemas"];

/** 화면 타입이 계약의 간편인증 카드 칸을 모두 받는지, 좁혀 읽는 단계와 칸 종류가 계약 값과 같은지 타입 검사가 본다 */
export const SIMPLE_AUTH_CARD_CONTRACT_FIELDS: [
  ContractFieldsCovered<S["SimpleAuthCardState"], SimpleAuthCardState>,
  ContractFieldsCovered<S["SimpleAuthField"], SimpleAuthField>,
  ContractFieldsCovered<S["SimpleAuthApp"], SimpleAuthApp>,
  ContractFieldsCovered<S["SimpleAuthSubmitRequest"], SimpleAuthValues>,
  SameValues<S["SimpleAuthStep"], SimpleAuthStep>,
  SameValues<S["SimpleAuthFieldKind"], SimpleAuthFieldKind>,
] = [{}, {}, {}, {}, true, true];
