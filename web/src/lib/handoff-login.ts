import { HANDOFF_TAB_PATTERN } from "./handoff.ts";

/**
 * 로그인 카드의 칸 API(`/api/chat/conversations/:id/handoffs/:handoffId/login`)가 돌려주는 상태다.
 * 계약은 `docs/features/browser/in-chat-login/design.md` 의 「PR1 카드 API」 가 갖는다. 값과 화면 글은 없다.
 */
export type LoginStep =
  | "CREDENTIALS"
  | "USERNAME"
  | "CODE"
  | "WRONG"
  | "DONE"
  | "SETTLED"
  | "UNKNOWN";

export type LoginField = "username" | "password" | "code";

export type LoginNotice =
  | "wrong"
  | "saved"
  | "save_unavailable"
  | "save_skipped"
  | "reenter"
  | "relogging";

/** 승인 카드의 단추다. `id` 는 그 문서와 단추에 묶인 번호이고, 누르면 서버가 같은 문서의 같은 단추를 누른다. */
export type LoginApprovalAction = {
  id: string;
  label: string;
  resend: boolean;
};

/**
 * 휴대폰 앱 승인 화면에서 서버가 읽은 안내, 남은 초, 단추다. 사이트 화면의 글이라 글자 그대로 그린다. 계약은
 * `docs/features/browser/in-chat-login/design.md` 의 「PR6 승인 화면 읽기」 가 갖는다.
 */
export type LoginApproval = {
  guide: string[];
  remaining: number | null;
  expired: boolean;
  actions: LoginApprovalAction[];
};

export type LoginCardState = {
  site: string;
  siteName: string;
  step: LoginStep;
  fields: LoginField[];
  notice: LoginNotice | null;
  /** 원격 화면으로 열 탭이다. 로그인 탭이 있으면 그 탭, 없으면 멈춘 탭이다. */
  tab: string | null;
  /** 승인 화면이면 그 안내와 단추, 아니면 `null` 이다. */
  approval: LoginApproval | null;
};

/** 승인 카드 단추 번호의 모양이다. */
export const LOGIN_ACTION_ID_PATTERN = /^[0-9a-f]{8,64}$/;

const STEPS: readonly LoginStep[] = [
  "CREDENTIALS",
  "USERNAME",
  "CODE",
  "WRONG",
  "DONE",
  "SETTLED",
  "UNKNOWN",
];
const FIELDS: readonly LoginField[] = ["username", "password", "code"];
const NOTICES: readonly LoginNotice[] = [
  "wrong",
  "saved",
  "save_unavailable",
  "save_skipped",
  "reenter",
  "relogging",
];

/**
 * 칸 API 아래의 동작이다. 카드 자리에 원격 화면을 열거나(`screen`), 원격 화면에서 로그인을 마쳤다고 알리거나(`done`), 승인 카드의 단추를
 * 누르거나(`action`, 본문 `{action}`), 시간이 지난 승인을 다시 요청한다(`retry`). `action` 밖에는 본문이 없다.
 */
export const LOGIN_STEPS = ["screen", "done", "action", "retry"] as const;
export type LoginStepCall = (typeof LOGIN_STEPS)[number];

/** 웹 서버 라우트가 받는 본문의 바이트 상한이다. Control Plane 의 상한과 같다. */
export const LOGIN_BODY_LIMIT = 4096;
/** 승인 카드 단추 누르기(`action`) 본문의 바이트 상한이다. Control Plane 의 상한과 같다. */
export const LOGIN_ACTION_BODY_LIMIT = 1024;

const isText = (value: unknown, max: number): value is string =>
  typeof value === "string" && value.length > 0 && value.length <= max;

/** 승인 칸의 모양을 본다. 없으면 `null`, 계약 밖이면 `undefined` 다. */
function safeApproval(value: unknown): LoginApproval | null | undefined {
  if (value === undefined || value === null) return null;
  if (typeof value !== "object") return undefined;
  const row = value as Record<string, unknown>;
  const { guide, actions } = row;
  const remaining = row.remaining ?? null;
  if (
    !Array.isArray(guide) ||
    guide.length > 3 ||
    !guide.every((line) => isText(line, 100)) ||
    (remaining !== null &&
      (!Number.isInteger(remaining) ||
        (remaining as number) < 0 ||
        (remaining as number) > 1800)) ||
    typeof row.expired !== "boolean" ||
    !Array.isArray(actions) ||
    actions.length > 4 ||
    !actions.every(
      (action) =>
        typeof action === "object" &&
        action !== null &&
        typeof action.id === "string" &&
        LOGIN_ACTION_ID_PATTERN.test(action.id) &&
        isText(action.label, 30) &&
        typeof action.resend === "boolean",
    )
  )
    return undefined;
  return {
    guide: guide as string[],
    remaining: remaining as number | null,
    expired: row.expired,
    actions: (actions as LoginApprovalAction[]).map(
      ({ id, label, resend }) => ({
        id,
        label,
        resend,
      }),
    ),
  };
}

/** 응답의 모양을 보고 계약 안이면 그 값을, 아니면 `null` 을 돌려준다. */
export function safeLoginCardState(value: unknown): LoginCardState | null {
  if (typeof value !== "object" || value === null) return null;
  const row = value as Record<string, unknown>;
  const fields = row.fields;
  const tab = row.tab ?? null;
  const notice = row.notice ?? null;
  const approval = safeApproval(row.approval);
  if (
    approval === undefined ||
    typeof row.site !== "string" ||
    typeof row.siteName !== "string" ||
    !STEPS.includes(row.step as LoginStep) ||
    !Array.isArray(fields) ||
    !fields.every((field) => FIELDS.includes(field as LoginField)) ||
    (notice !== null && !NOTICES.includes(notice as LoginNotice)) ||
    (tab !== null &&
      (typeof tab !== "string" || !HANDOFF_TAB_PATTERN.test(tab)))
  )
    return null;
  return {
    site: row.site,
    siteName: row.siteName,
    step: row.step as LoginStep,
    fields: fields as LoginField[],
    notice: notice as LoginNotice | null,
    tab: tab as string | null,
    approval,
  };
}

/** 브라우저에 그대로 넘기는 오류 코드와 그 문구다. 그 밖의 코드는 `INTERNAL_ERROR` 다. */
export const LOGIN_ERROR_MESSAGES: Record<string, string> = {
  BROWSER_LOGIN_BUSY: "로그인하는 중이에요. 잠시 뒤 다시 해 주세요.",
  BROWSER_HUMAN_HELD:
    "「직접 할게요」로 브라우저를 쓰는 중이에요. 돌려준 뒤 다시 해 주세요.",
  CONVERSATION_NOT_FOUND: "이 로그인 카드는 이미 닫혔어요.",
  VALIDATION_FAILED: "넣은 값을 다시 확인해 주세요.",
  INTERNAL_ERROR: "로그인하지 못했어요. 「화면 보기」로 직접 로그인해 주세요.",
};

/** 오류 코드의 화면 문구다. */
export function loginErrorMessage(code: string): string {
  return LOGIN_ERROR_MESSAGES[code] ?? LOGIN_ERROR_MESSAGES.INTERNAL_ERROR;
}

/** 단계와 직전 결과로 카드에 보일 안내다. 모델이 쓴 글로 그리지 않는다(설계 DECISION19). */
export function loginCardText(state: LoginCardState): string | null {
  if (state.notice === "relogging")
    return "저장한 로그인 정보로 다시 로그인하고 있어요. 잠시만 기다려 주세요.";
  if (state.notice === "reenter")
    return "로그인 정보를 저장하려면 방금 넣은 아이디와 비밀번호를 한 번 더 넣어 주세요.";
  if (state.notice === "wrong" || state.step === "WRONG")
    return "아이디나 비밀번호가 맞지 않아요.";
  if (state.step === "DONE") {
    if (state.notice === "saved")
      return "로그인 정보를 저장했어요. 다음부터 끊기면 이 정보로 다시 로그인해요.";
    if (state.notice === "save_unavailable")
      return "지금은 로그인 정보를 저장할 수 없어요.";
    return "로그인했어요.";
  }
  if (state.step === "CODE") return "문자로 받은 인증번호를 넣어 주세요.";
  if (state.step === "SETTLED")
    return "휴대폰에서 승인해 주세요. 끝났으면 「로그인을 마쳤어요」를 눌러 주세요.";
  return null;
}

export type LoginCallResult =
  | { ok: true; state: LoginCardState }
  | { ok: false; code: string; message: string };

/** 로그인 카드의 상태를 읽거나(`values` 없음) 값을 넣어 제출한다. 오류 문구는 코드로 정한다. */
export function callLoginCard(
  conversationId: string,
  handoffId: string,
  values?: Partial<Record<LoginField, string>>,
): Promise<LoginCallResult> {
  return loginRequest(
    `/api/chat/conversations/${conversationId}/handoffs/${handoffId}/login`,
    values === undefined
      ? { cache: "no-store" }
      : {
          method: "POST",
          headers: { "Content-Type": "application/json" },
          body: JSON.stringify(values),
          cache: "no-store",
        },
  );
}

/**
 * 칸 API 아래 동작을 부른다. 원격 화면을 열면 돌려준 상태의 `tab` 이 화면으로 열 탭이다. 승인 카드 단추(`action`)는 그 단추 번호를
 * 본문으로 보낸다.
 */
export function callLoginStep(
  conversationId: string,
  handoffId: string,
  step: LoginStepCall,
  actionId?: string,
): Promise<LoginCallResult> {
  return loginRequest(
    `/api/chat/conversations/${conversationId}/handoffs/${handoffId}/login/${step}`,
    actionId === undefined
      ? { method: "POST", cache: "no-store" }
      : {
          method: "POST",
          headers: { "Content-Type": "application/json" },
          body: JSON.stringify({ action: actionId }),
          cache: "no-store",
        },
  );
}

async function loginRequest(
  url: string,
  init: RequestInit,
): Promise<LoginCallResult> {
  try {
    const response = await fetch(url, init);
    const body: unknown = await response.json().catch(() => null);
    const state = response.ok ? safeLoginCardState(body) : null;
    if (state) return { ok: true, state };
    const code =
      typeof body === "object" && body !== null && "code" in body
        ? String((body as { code: unknown }).code)
        : "INTERNAL_ERROR";
    return { ok: false, code, message: loginErrorMessage(code) };
  } catch {
    return {
      ok: false,
      code: "INTERNAL_ERROR",
      message: loginErrorMessage("INTERNAL_ERROR"),
    };
  }
}
