import { HANDOFF_TAB_PATTERN } from "./handoff.ts";
import {
  isLoginPngDataUri,
  safeStepParts,
  type LoginAccount,
  type LoginCaptcha,
  type LoginConsent,
  type LoginChoice,
  type LoginCodeRequest,
} from "./handoff-login-steps.ts";
import { isWayId, safeWays, type LoginWays } from "./handoff-login-ways.ts";
import { loginFace, loginTarget, type LoginFaceState } from "./login-face.ts";

/**
 * 로그인 카드의 칸 API(`/api/chat/conversations/:id/handoffs/:handoffId/login`)가 돌려주는 상태다.
 * 계약은 `docs/features/browser/in-chat-login/design.md` 의 「PR1 카드 API」 가 갖는다. 값과 화면 글은 없다.
 */
/** 카드 단계다. 동의(`CONSENT`)와 계정 고르기(`ACCOUNT`)는 허용 단추나 계정 항목이 있으면 서버의 `screen` 과 상관없이 카드로 그린다. */
export type LoginStep = (typeof STEPS)[number];

export type LoginField = (typeof FIELDS)[number];

export type LoginNotice =
  | "wrong"
  | "saved"
  | "save_unavailable"
  | "save_skipped"
  | "reenter"
  | "relogging"
  | "unfilled";

/**
 * 카드에 덧붙이는 안내다. `checking` 은 원격 화면의 「다 했어요」 를 서버가 아직 확인하는 중, `not_done` 은 그 확인이 뒤늦게 끝났는데 로그인이 안 됨,
 * `not_accepted` 는 사이트가 까닭 없이 로그인을 받지 않음, `no_response` 는 「다시 해 보기」 에 사이트가 응답하지 않아 값을 넣지 않음,
 * `no_response_blocked` 는 앞서 사이트가 로그인을 막은 카드의 같은 때다. 다시 해 보기를 권하지 않는다.
 */
export type LoginHint = (typeof HINTS)[number];

/**
 * 판단이 고른 화면 단추의 쓰임이다. 카드는 쓰임과 상관없이 화면 글을 보인다. 결제, 탈퇴, 동의, 비밀 드러냄은 계약의 금지 쓰임이라 서버가 카드에 보내지
 * 않고, 오면 카드 모양 검사가 받지 않는다.
 */
export type LoginButtonUse =
  | (typeof USES)[number]
  | "PAYMENT"
  | "WITHDRAW"
  | "CONSENT"
  | "SECRET";

/**
 * 카드에 올린 화면 단추다. `id` 는 그 문서와 단추에 묶인 번호이고, 누르면 서버가 같은 문서의 같은 단추를 누른다. 화면 글 `label` 을 자르지 않고
 * 그대로 보인다.
 */
export type LoginApprovalAction = {
  id: string;
  label: string;
  resend: boolean;
  use: LoginButtonUse | null;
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
  /** 휴대폰 앱에 넣을 코드다. 없으면 `null` 이다. */
  code: string | null;
  /** 앱으로 찍을 QR 의 PNG data URL 이다. 없으면 `null` 이다. */
  qr: string | null;
  /** "새 코드 받기" 의 번호다. 앱에 옮길 것이 없는 승인 화면이면 `null` 이다. */
  refresh: string | null;
  /** "앱에서 승인했어요" 의 번호다. 누르면 서버가 사이트 화면의 확인 단추를 누른다. 그런 단추가 없는 화면이면 `null` 이다 */
  confirm: string | null;
};

/** 고른 간편 로그인으로 넘어간 계정 사이트다. 계정 로그인 칸을 보이는 동안만 있다. */
export type LoginProvider = {
  site: string;
  siteName: string;
  /** 공개로 확인한 제공자 이름이다. 이름표나 도메인과 같으면 없다. 카드의 이름은 `loginFace` 가 고른다 */
  publicSiteName?: string;
  name: string;
  faviconDataUri?: string;
  /** `site` 가 고른 단추의 서비스인지 서버가 확인하지 못했으면 `true` 다. 카드가 실제 도메인을 보인다. */
  confirmSite?: boolean;
};

export type LoginCardState = {
  site: string;
  /** 카드 색을 고르는 이름표의 주소다. 옛 서버에는 없다. */
  markSite?: string;
  /** 이름표이고, 이름표가 없으면 등록 도메인이다. */
  siteName: string;
  /** 공개로 확인한 사이트 이름이다. 이름표나 도메인과 같으면 없다. 카드의 이름은 `loginFace` 가 고른다. */
  publicSiteName?: string;
  faviconDataUri?: string;
  step: LoginStep;
  fields: LoginField[];
  notice: LoginNotice | null;
  /** 사람이 고른 간편 로그인 단추를 누르지 못했으면 그 방식의 이름이다. 없으면 `null` 이다. 옛 웹이 모르는 `notice` 를 받지 않게 따로 온다. */
  unpressed: string | null;
  /** 덧붙이는 안내다. 없거나 이 웹이 모르는 값이면 `null` 이다. */
  hint: LoginHint | null;
  /** 사람이 낸 값을 서버가 사이트에 넣지 않은 까닭이다. 사람의 다음 제출이나 누르기, 화면 열기, "다 했어요" 까지 카드를 읽을 때마다 온다. 없거나 모르는 까닭이면 `null` 이다. */
  refusedReason: "site_changed" | null;
  /** 값을 넣지 않을 때 로그인 화면이 옮겨 가 있던 등록 도메인이다. 까닭이 없으면 `null` 이다. */
  refusedSite: string | null;
  /** 서버가 늘 비워 보낸다. 웹은 이 값을 쓰지 않고 모양만 본다. */
  tab: string | null;
  /** 승인 화면이면 그 안내와 단추, 아니면 `null` 이다. */
  approval: LoginApproval | null;
  /** 간편 로그인 선택지다. 계약은 `docs/features/browser/in-chat-login/design.md` 의 「PR7 간편 로그인 단추 알아보기」 가 갖는다. */
  providers: LoginChoice[];
  /** 고른 간편 로그인의 계정 사이트다. 없으면 `null` 이다. */
  provider: LoginProvider | null;
  /** 그 사이트에 기억한 간편 로그인이다. 있으면 선택지 없이 카드마다 한 번 고른다(설계 「PR7 로그인 방식 저장」 의 기억한 방식의 카드). */
  method: LoginChoice | null;
  /** `primary` 면 카드로 할 수 없는 화면이라 「화면 열기」 가 큰 주 단추다(설계 「PR8 단계와 카드」). */
  screen: "primary" | "secondary";
  /** 2단계 인증 화면의 인증번호 요청 단추다. 카드에서 누르면 `action` 으로 그 번호를 보낸다. */
  codeRequests: LoginCodeRequest[];
  /** 보안 질문 화면의 질문 글이다. 사이트 화면의 글이라 글자 그대로 그린다. */
  question: string | null;
  /** 그림 글자 화면의 그림이다. 없으면 `null` 이다. */
  captcha: LoginCaptcha | null;
  /** 동의 안내와 계정 고르기 항목이다. 사람이 누르면 그 번호로 `action` 을 부른다. */
  consent: LoginConsent | null;
  accounts: LoginAccount[];
  /** 서버가 사람이 누른 일을 하는 동안(`WORKING`)의 누른 종류다. 그 밖에는 `null` 이다. */
  working: LoginWorking | null;
  /** 사이트가 보인 거부 문구(`REJECTED`, 제출한 칸으로 돌아온 `CREDENTIALS` 와 `WRONG`)나 판단이 쓴 안내 한 줄(`HUMAN`, `NOT_LOGIN`, `CAPTCHA`)이다. 넣은 값으로 가린 글에서 꺼낸다. 없으면 `null` 이다. */
  siteMessage: string | null;
  /** 사이트가 받지 않은 카드 값을 카드가 닫힐 때 확인 안 됨으로 저장할 것이면 `unverified` 다. 아직 저장한 것은 아니다. */
  saved: "unverified" | null;
  /** 이 로그인의 값을 저장하는지다. 없으면 `null` 이고 저장 안내를 보이지 않는다. */
  valueSaving: LoginValueSaving | null;
  /** 사람 할 일(`HUMAN`)의 방식을 판단이 쓴 글이다(예: 휴대폰 앱 승인). 그 밖이거나 옛 서버면 `null` 이다. */
  humanMethod: string | null;
  /** 사람 할 일(`HUMAN`)에서 판단이 고른 그 화면의 이름 글이다. 카드 제목이 화면 글 그대로 무엇이 떴는지를 보인다. 없으면 `null` 이다. */
  humanTitle: string | null;
  /** 로그인 방법 고르기다. 방법이 하나뿐이거나 옛 서버면 `null` 이다. */
  ways: LoginWays | null;
  /** 승인 화면 밖의 사람 할 일에서 판단이 고른 화면 단추다. 누르면 그 번호로 `action` 을 부른다. */
  choices: LoginApprovalAction[];
};

/**
 * 받은 아이디와 비밀번호를 저장하는지다. `unknown` 은 화면을 아직 판단하지 않아 모른다. `storedUnused` 는 전에 저장한 값이 있는데 넣지
 * 않았다는 뜻이다(docs/features/connectors/card-statement/design.md 의 「화면을 읽기 전에 뜨는 카드」).
 */
export type LoginValueSaving = {
  state: (typeof SAVING_STATES)[number];
  reason: (typeof SAVING_REASONS)[number] | null;
  storedUnused: boolean;
};

/** 접힌 줄에 보일 누른 종류다. 계약은 설계 「PR11 접힌 줄과 서버 단계」 가 갖는다. */
export type LoginWorking = (typeof WORKING_KINDS)[number];

/** 간편 로그인 단추 글과 이름의 글자 상한이다. Control Plane 의 상한과 같다. */
export const LOGIN_OPTION_LENGTH = 40;

/** 승인 카드 단추 번호의 모양이다. */
export const LOGIN_ACTION_ID_PATTERN = /^[0-9a-f]{8,64}$/;

const STEPS = [
  "CREDENTIALS",
  "USERNAME",
  "CODE",
  "QUESTION",
  "CAPTCHA",
  "WRONG",
  "DONE",
  "HUMAN",
  "UNKNOWN",
  "JUDGING",
  "NOT_LOGIN",
  "CONSENT",
  "ACCOUNT",
  "WORKING",
  "REJECTED",
  "METHOD",
] as const;
const WORKING_KINDS = [
  "credentials",
  "code",
  "answer",
  "provider",
  "consent",
  "account",
  "request",
] as const;
const HINTS = [
  "checking",
  "not_done",
  "not_accepted",
  "no_response",
  "no_response_blocked",
] as const;
/**
 * 접힌 줄의 글이다. 누른 종류마다 설계의 「PR11 접힌 줄과 서버 단계」 표와 같다. 간편 로그인은 누르기 전에 계정 사이트를 모르므로 고른 제공자
 * 이름(`providerName`)을 따로 받는다.
 */
export function workingText(
  state: LoginFaceState,
  working: LoginWorking,
  providerName?: string | null,
): string {
  switch (working) {
    case "credentials":
      return `${loginFace(state).name || "사이트"} 로그인 정보를 확인했어요. 로그인해 볼게요.`;
    case "code":
      return "인증번호를 확인했어요. 로그인해 볼게요.";
    case "answer":
      return "입력한 내용을 확인했어요. 로그인해 볼게요.";
    case "provider":
      return `${state.provider ? loginFace(state).name : (providerName ?? "간편")} 로그인을 확인했어요. 로그인해 볼게요.`;
    case "consent":
      return "동의를 확인했어요. 계속해 볼게요.";
    case "account":
      return "계정을 확인했어요. 계속해 볼게요.";
    case "request":
      return "요청을 확인했어요. 계속해 볼게요.";
  }
}

/** 서버가 누른 일을 하는 동안(`WORKING`) 접힌 줄의 글이다. 원격 화면의 「다 했어요」 를 확인하는 중이면 누른 종류와 상관없이 그 글이다. */
export function workingLineText(
  state: LoginCardState,
  providerName?: string | null,
): string | null {
  if (state.step !== "WORKING") return null;
  if (state.hint === "checking")
    return "로그인을 확인하고 있어요. 끝나면 이어서 할게요.";
  return state.working ? workingText(state, state.working, providerName) : null;
}

/** 카드 칸으로 누른 종류다. 서버의 `BrowserLogins.pressedKind` 와 같다. 아이디나 비밀번호, 인증번호, 그 밖(보안 질문의 답, 그림 글자) 순이다. */
export function pressedWorking(fields: readonly LoginField[]): LoginWorking {
  if (fields.includes("username") || fields.includes("password"))
    return "credentials";
  return fields.includes("code") ? "code" : "answer";
}

/** 사이트 거부 문장이다(스펙 DECISION120). 사이트는 `이름 (주소)` 로 부르고(스펙 REQ41), 문구가 있으면 콜론 뒤에 그대로 붙인다. */
export function rejectedText(
  state: LoginFaceState,
  siteMessage: string | null,
): string {
  const refused = `${loginFace(state).address || "사이트"} 사이트가 로그인을 받지 않았어요`;
  return siteMessage ? `${refused}: ${siteMessage}` : `${refused}.`;
}

/** 사이트 문구의 글자 상한이다. Control Plane 이 자르는 길이와 같다. */
const SITE_MESSAGE_LENGTH = 100;
/** 카드가 받는 단추 쓰임이다. 금지 쓰임은 받지 않는다. */
const USES = [
  "RESEND",
  "OTHER_METHOD",
  "CODE_LOGIN",
  "CANCEL",
  "CONTINUE",
] as const;
/** 승인 단추 글의 글자 상한이다. Control Plane 이 요소 글을 자르는 길이와 같다. */
const ACTION_LABEL_LENGTH = 80;
/** 앱에 넣을 코드의 글자 상한이다. Control Plane 의 상한과 같다. */
const APP_CODE_LENGTH = 40;
/** QR 그림 data URL 의 글자 상한이다. 보안문자 그림의 상한과 같다. */
const QR_IMAGE_LENGTH = 200_022;
const FIELDS = ["username", "password", "code", "answer", "captcha"] as const;
const SAVING_STATES = ["saved", "not_saved", "unknown"] as const;
const SAVING_REASONS = ["financial", "unjudged"] as const;
const NOTICES: readonly LoginNotice[] = [
  "wrong",
  "saved",
  "save_unavailable",
  "save_skipped",
  "reenter",
  "relogging",
  "unfilled",
];

/**
 * 칸 API 아래의 동작이다. 카드 자리에 원격 화면을 열거나(`screen`), 원격 화면에서 로그인을 마쳤다고 알리거나(`done`), 승인 카드의 단추를
 * 누르거나(`action`, 본문 `{action}`), 시간이 지난 승인을 다시 요청한다(`retry`). 인증번호 요청 단추와 "다른 그림" 도 `action` 으로 누른다.
 * 카드에서 고른 간편 로그인(`method`, 본문 `{id}`)은 서버가 그 번호의 단추를 눌러 계정 로그인 화면을 따라간다. 그 밖에는 본문이 없다.
 */
export const LOGIN_STEPS = [
  "screen",
  "done",
  "action",
  "retry",
  "method",
] as const;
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
    typeof row.expired !== "boolean"
  )
    return undefined;
  const shown = safeActions(actions);
  const code = row.code ?? null;
  const qr = row.qr ?? null;
  const refresh = row.refresh ?? null;
  const confirm = row.confirm ?? null;
  if (
    shown === undefined ||
    (code !== null && !isText(code, APP_CODE_LENGTH)) ||
    (qr !== null && !isLoginPngDataUri(qr, QR_IMAGE_LENGTH)) ||
    (refresh !== null && !isWayId(refresh)) ||
    (confirm !== null && !isWayId(confirm))
  )
    return undefined;
  return {
    guide: guide as string[],
    remaining: remaining as number | null,
    expired: row.expired,
    actions: shown,
    code,
    qr,
    refresh,
    confirm,
  };
}

/** 화면 단추 목록의 모양을 본다. 승인 단추와 사람 할 일의 선택 단추가 같은 모양이다. 계약 밖이면 `undefined` 다. */
function safeActions(value: unknown): LoginApprovalAction[] | undefined {
  if (
    !Array.isArray(value) ||
    value.length > 4 ||
    !value.every(
      (action) =>
        typeof action === "object" &&
        action !== null &&
        typeof action.id === "string" &&
        LOGIN_ACTION_ID_PATTERN.test(action.id) &&
        isText(action.label, ACTION_LABEL_LENGTH) &&
        typeof action.resend === "boolean" &&
        (action.use === undefined ||
          action.use === null ||
          (USES as readonly string[]).includes(action.use)),
    )
  )
    return undefined;
  return (value as LoginApprovalAction[]).map(({ id, label, resend, use }) => ({
    id,
    label,
    resend,
    use: use ?? null,
  }));
}

/** 계정 사이트 칸의 모양을 본다. 없으면 `null`, 계약 밖이면 `undefined` 다. */
function safeProvider(value: unknown): LoginProvider | null | undefined {
  if (value === undefined || value === null) return null;
  if (typeof value !== "object") return undefined;
  const { site, siteName, publicSiteName, name, faviconDataUri, confirmSite } =
    value as Record<string, unknown>;
  if (
    !isText(site, 253) ||
    !isText(siteName, 253) ||
    !isText(name, LOGIN_OPTION_LENGTH)
  )
    return undefined;
  return {
    site,
    siteName,
    name,
    ...safePublicName(publicSiteName),
    ...safeFavicon(faviconDataUri),
    ...(confirmSite === true ? { confirmSite } : {}),
  };
}

/** 공개 이름은 화면 표시라 모양이 다르면 카드를 버리지 않고 그 이름만 뺀다. 글의 규칙은 `loginFace` 가 본다. */
function safePublicName(value: unknown) {
  return isText(value, 253) ? { publicSiteName: value } : {};
}

/** Control Plane의 PNG 24 KiB 상한을 base64 주소 길이로 검사한다. */
function safeFavicon(value: unknown) {
  const maxLength = "data:image/png;base64,".length + ((24 * 1024) / 3) * 4;
  return isLoginPngDataUri(value, maxLength) ? { faviconDataUri: value } : {};
}

/** 저장 안내만 정하는 칸이라 모양이 달라도 카드를 버리지 않는다. 저장한다고 잘못 알리지 않게 안내 없이 그린다. */
function safeValueSaving(value: unknown): LoginValueSaving | null {
  if (typeof value !== "object" || value === null) return null;
  const row = value as Record<string, unknown>;
  const state = SAVING_STATES.find((known) => known === row.state);
  if (!state || typeof row.storedUnused !== "boolean") return null;
  return {
    state,
    reason: SAVING_REASONS.find((known) => known === row.reason) ?? null,
    storedUnused: row.storedUnused,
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
  const provider = safeProvider(row.provider);
  const parts = safeStepParts(row);
  const ways = safeWays(row.ways);
  const working = row.working ?? null;
  const siteMessage = row.siteMessage ?? null;
  const saved = row.saved ?? null;
  const humanMethod = row.humanMethod ?? null;
  const humanTitle = row.humanTitle ?? null;
  // 옛 서버와 브라우저 테스트의 대역 응답에는 선택 단추 칸이 없다
  const choices = safeActions(row.choices ?? []);
  // 브라우저 테스트의 대역 응답에는 칸이 없다. 카드로 할 수 없는 단계만 큰 화면 단추로 둔다
  const screen =
    row.screen ??
    (row.step === "UNKNOWN" || row.step === "NOT_LOGIN"
      ? "primary"
      : "secondary");
  if (
    (screen !== "primary" && screen !== "secondary") ||
    approval === undefined ||
    provider === undefined ||
    parts === null ||
    ways === undefined ||
    typeof row.site !== "string" ||
    typeof row.siteName !== "string" ||
    (row.markSite !== undefined && typeof row.markSite !== "string") ||
    !STEPS.includes(row.step as LoginStep) ||
    !Array.isArray(fields) ||
    !fields.every((field) => FIELDS.includes(field as LoginField)) ||
    (notice !== null && !NOTICES.includes(notice as LoginNotice)) ||
    (working !== null && !WORKING_KINDS.includes(working as LoginWorking)) ||
    (siteMessage !== null &&
      (typeof siteMessage !== "string" ||
        siteMessage.length > SITE_MESSAGE_LENGTH)) ||
    (saved !== null && saved !== "unverified") ||
    (humanMethod !== null &&
      (typeof humanMethod !== "string" ||
        humanMethod.length > SITE_MESSAGE_LENGTH)) ||
    (humanTitle !== null &&
      (typeof humanTitle !== "string" ||
        humanTitle.length > SITE_MESSAGE_LENGTH)) ||
    choices === undefined ||
    (tab !== null &&
      (typeof tab !== "string" || !HANDOFF_TAB_PATTERN.test(tab)))
  )
    return null;
  return {
    site: row.site,
    siteName: row.siteName,
    ...(typeof row.markSite === "string" ? { markSite: row.markSite } : {}),
    ...safePublicName(row.publicSiteName),
    ...safeFavicon(row.faviconDataUri),
    step: row.step as LoginStep,
    fields: fields as LoginField[],
    notice: notice as LoginNotice | null,
    // 안내만 바꾸는 칸이라 모양이 달라도 카드를 버리지 않고 안내 없이 그린다
    unpressed: isText(row.unpressed, LOGIN_OPTION_LENGTH)
      ? row.unpressed
      : null,
    hint: HINTS.find((known) => known === row.hint) ?? null,
    refusedReason:
      row.refusedReason === "site_changed" ? row.refusedReason : null,
    refusedSite: isText(row.refusedSite, 253) ? row.refusedSite : null,
    tab: tab as string | null,
    approval,
    provider,
    screen: screen as LoginCardState["screen"],
    ...parts,
    ways,
    working: working as LoginWorking | null,
    siteMessage: siteMessage as string | null,
    saved: saved as "unverified" | null,
    valueSaving: safeValueSaving(row.valueSaving),
    humanMethod: humanMethod as string | null,
    humanTitle: humanTitle as string | null,
    choices,
  };
}

/**
 * 간편 로그인 이름 뒤에 붙일 조사다. 끝 글자에 받침이 있으면 "으로", 없거나 ㄹ 받침이면 "로" 다. 한글이 아니면 "로" 다.
 * 예: 카카오로, 구글로, 페이스북으로.
 */
export function withRo(name: string): string {
  const last = name.charCodeAt(name.length - 1);
  if (last < 0xac00 || last > 0xd7a3) return `${name}로`;
  const final = (last - 0xac00) % 28;
  return final === 0 || final === 8 ? `${name}로` : `${name}으로`;
}

/** 휴대폰 앱에 옮길 코드나 QR 의 카드인가. 시간이 지나 둘 다 비었어도 새로 받을 수 있으면 참이다. */
export function onPhone(approval: LoginApproval | null): boolean {
  return Boolean(approval?.refresh);
}

/** 브라우저에 그대로 넘기는 오류 코드와 그 문구다. 그 밖의 코드는 `INTERNAL_ERROR` 다. */
export const LOGIN_ERROR_MESSAGES: Record<string, string> = {
  BROWSER_LOGIN_BUSY: "로그인하는 중이에요. 잠시 뒤 다시 해 주세요.",
  BROWSER_HUMAN_HELD:
    "「직접 할게요」로 브라우저를 쓰는 중이에요. 돌려준 뒤 다시 해 주세요.",
  CONVERSATION_NOT_FOUND: "이 로그인 카드는 이미 닫혔어요.",
  VALIDATION_FAILED: "넣은 값을 다시 확인해 주세요.",
  BROWSER_LOGIN_NOT_DONE:
    "아직 로그인이 안 됐어요. 카드의 안내대로 남은 단계를 마친 뒤 다시 눌러 주세요.",
  BROWSER_LOGIN_NOT_REOPENABLE: "이 로그인은 다시 열 수 없어요.",
  INTERNAL_ERROR: "로그인하지 못했어요. 「화면 열기」로 직접 로그인해 주세요.",
};

/** 오류 코드의 화면 문구다. */
export function loginErrorMessage(code: string): string {
  return LOGIN_ERROR_MESSAGES[code] ?? LOGIN_ERROR_MESSAGES.INTERNAL_ERROR;
}

/** 고른 간편 로그인 단추를 누르지 못했다는 안내다. 머리 띠의 단계 안내를 가리지 않게 칸 위에서만 쓴다. */
export function unpressedText(state: LoginCardState): string | null {
  return state.unpressed
    ? `${state.unpressed} 단추를 누르지 못했어요. 화면을 열어 직접 로그인해 주세요.`
    : null;
}

/**
 * 다른 사이트라 낸 값을 넣지 않았다는 안내다. 사람이 맞는 사이트인지 판단하도록 옮겨 간 사이트를 이름이 아닌 도메인으로 쓴다. 지금 카드가 그 사이트가
 * 아니면 칸이나 기억한 간편 로그인이 있을 때만 지금 사이트를 말한다. 확인 창이 떠 화면을 읽지 못한 카드에는 그것이 없다. 원래 사이트로 돌아온
 * 것인지 제3의 사이트로 또 옮겨 간 것인지는 응답으로 알 수 없어, 맞는 곳인지 사람에게 확인하게 한다.
 */
export function refusedText(state: LoginCardState): string | null {
  if (state.refusedReason !== "site_changed") return null;
  const moved = state.refusedSite;
  const site = shownLoginSite(state);
  // 다시 넣어 달라는 칸은 사이트에 넣지 않고 저장만 한다
  const unused = state.notice === "reenter" ? "저장하지" : "넣지";
  const why = `로그인 화면이 다른 사이트${moved ? `(${moved})` : ""}로 바뀌어 값을 ${unused} 않았어요.`;
  // 기억한 간편 로그인이 있으면 카드가 칸을 숨기고 그 단추만 보인다
  const act = state.method ? "아래 단추로 로그인해" : "다시 넣어";
  const asks = state.method !== null || state.fields.length > 0;
  const reading = state.step === "JUDGING";
  if (moved !== null && moved === site)
    return asks || reading
      ? `${why} ${site} 이 맞을 때만 ${act} 주세요.`
      : `${why} ${site} 이 맞는지 화면을 열어 확인해 주세요.`;
  if (reading) return why;
  return asks && moved && site
    ? `${why} 지금은 ${site} 화면이에요. 로그인하려던 곳이 ${site} 일 때만 ${act} 주세요.`
    : `${why} 지금 어느 사이트인지 화면을 열어 확인해 주세요.`;
}

/** 늦게 끝난 「다 했어요」 의 거절과 사이트가 까닭 없이 받지 않은 로그인의 안내다. 머리 띠의 단계 안내를 가리지 않게 칸 위에서만 쓴다. */
export function hintText(state: LoginCardState): string | null {
  if (state.hint === "not_done")
    return loginErrorMessage("BROWSER_LOGIN_NOT_DONE");
  return state.hint === "not_accepted"
    ? "사이트가 로그인을 받지 않았어요. 화면을 열어 확인해 주세요."
    : null;
}

/**
 * 비밀번호 칸 아래에 둘 저장 안내다. 저장하는 로그인일 때만 저장한다고 말하고, 화면을 판단하기 전이면 금융 사이트가 아닐 때만 저장한다고
 * 한다. 금융 사이트면 저장하지 않는다고 말한다. 그 밖에 저장하지 않으면(사용자가 끈 스위치) 안내가 없다.
 */
export function savingText(state: LoginCardState): string | null {
  if (state.valueSaving?.state === "saved")
    return "로그인 정보를 저장해 다음부터 자동으로 로그인해요.";
  if (state.valueSaving?.state === "unknown")
    return "금융 사이트가 아니면 다음에 다시 쓰게 저장해요.";
  return state.valueSaving?.reason === "financial"
    ? "금융 사이트라 저장하지 않고 이번 로그인에만 써요."
    : null;
}

/** 전에 저장한 값을 넣지 않은 카드의 안내다. 금융 사이트로 판단했을 때만 그 까닭을 말한다. */
export function storedUnusedText(state: LoginCardState): string | null {
  if (!state.valueSaving?.storedUnused) return null;
  return state.valueSaving.reason === "financial"
    ? "금융 사이트라 저장한 값을 넣지 않았어요."
    : "저장한 값을 넣지 않았어요.";
}

/** 끝난 로그인의 저장 안내다. 저장했는지 알릴 것이 없으면 `null` 이다. */
export function doneSavingText(state: LoginCardState): string | null {
  // 원래 사이트와 간편 로그인 계정 가운데 어느 쪽이 금융 사이트인지 응답이 알리지 않으므로 단정하지 않는다
  if (
    state.valueSaving?.state === "saved" &&
    state.valueSaving.reason === "financial"
  )
    return "금융 사이트의 로그인 정보는 저장하지 않고, 다른 로그인 정보만 저장했어요.";
  if (state.notice === "saved" || state.notice === "save_unavailable")
    return loginCardText(state);
  if (state.valueSaving?.state !== "not_saved") return null;
  if (state.valueSaving.reason === "financial")
    return "금융 사이트라 저장하지 않았어요.";
  return state.valueSaving.reason === "unjudged"
    ? "로그인 정보를 저장하지 않았어요."
    : null;
}

/** 단계와 직전 결과로 카드에 보일 안내다. 모델이 쓴 글로 그리지 않는다(설계 DECISION19). */
export function loginCardText(state: LoginCardState): string | null {
  if (state.notice === "relogging")
    return "저장한 로그인 정보로 다시 로그인하고 있어요. 잠시만 기다려 주세요.";
  if (state.notice === "reenter")
    return "다음에 자동으로 로그인하도록 아이디와 비밀번호를 저장할까요?";
  // 보낸 값을 사이트 화면에 넣지 못했다. 카드는 접지 않고 넣던 칸을 그대로 둔다
  if (state.notice === "unfilled")
    return "값을 넣지 못했어요. 화면에서 직접 해 주세요.";
  if (state.notice === "wrong" || state.step === "WRONG")
    return "아이디나 비밀번호가 맞지 않아요.";
  if (state.step === "DONE") {
    if (state.notice === "saved")
      return "로그인 정보를 저장했어요. 다음부터 끊기면 이 정보로 다시 로그인해요.";
    if (state.notice === "save_unavailable")
      return "지금은 로그인 정보를 저장할 수 없어요.";
    return "로그인했어요.";
  }
  if (state.step === "CODE") {
    if (!state.fields.includes("code"))
      return "인증번호를 받을 곳을 골라 주세요.";
    return state.codeRequests.length > 0
      ? "받은 인증번호를 넣어 주세요."
      : "문자로 받은 인증번호를 넣어 주세요.";
  }
  if (state.step === "QUESTION") return "화면의 질문에 답해 주세요.";
  if (state.step === "CAPTCHA") return "그림을 보고 질문에 답해 주세요.";
  if (state.step === "METHOD") return "어떤 방법으로 로그인할까요?";
  if (state.step === "JUDGING") return "로그인 화면을 읽고 있어요.";
  if (state.step === "CONSENT")
    return state.consent?.allow
      ? "알려 줄 정보를 확인해 주세요."
      : "화면에서 직접 동의해 주세요.";
  if (state.step === "ACCOUNT")
    return state.accounts.length > 0
      ? "로그인할 계정을 골라 주세요."
      : "화면에서 직접 계정을 골라 주세요.";
  // 판단이 쓴 한 줄은 머리 띠가 보인다. 정해 둔 문구는 그 글이 없을 때만 쓴다
  if (state.step === "NOT_LOGIN" && !state.siteMessage)
    return "로그인 화면을 찾지 못했어요. 화면에서 직접 로그인하거나, 이미 마쳤으면 「로그인을 마쳤어요」를 눌러 주세요.";
  if (state.step === "WORKING") return workingLineText(state);
  if (state.step === "REJECTED" && state.hint === "no_response")
    return `${loginFace(state).address || "사이트"} 사이트가 응답하지 않아요. 잠시 뒤 다시 해 보기를 눌러 주세요.`;
  if (state.step === "REJECTED" && state.hint === "no_response_blocked")
    return `${loginFace(state).address || "사이트"} 사이트가 응답하지 않아요. 화면에서 직접 확인해 주세요.`;
  if (state.step === "REJECTED") return rejectedText(state, state.siteMessage);
  return null;
}

export type LoginCallResult =
  | { ok: true; state: LoginCardState }
  | { ok: false; code: string; message: string };

/** 카드가 값을 받는다고 보이는 사이트다. 간편 로그인의 계정 화면이면 계정 사이트다. */
export function shownLoginSite(state: LoginCardState): string {
  return loginTarget(state).site;
}

/**
 * 로그인 카드의 상태를 읽거나(`values` 없음) 값을 넣어 제출한다. `values.site` 는 그 값을 받은 카드의 사이트다. 로그인 탭이 다른 사이트로
 * 옮겨 갔으면 서버가 값을 넣지 않고 새 사이트의 카드를 돌려준다. 오류 문구는 코드로 정한다.
 */
export function callLoginCard(
  conversationId: string,
  handoffId: string,
  values?: Partial<Record<LoginField | "site", string>>,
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
 * 칸 API 아래 동작을 부른다. 원격 화면은 탭 번호 없이 지금 화면을 연다. 카드 단추(`action`)는 그 단추 번호를,
 * 간편 로그인(`method`)은 고른 선택지의 번호를 본문으로 보낸다.
 */
export function callLoginStep(
  conversationId: string,
  handoffId: string,
  step: LoginStepCall,
  body?: { action: string } | { id: string },
): Promise<LoginCallResult> {
  return loginRequest(
    `/api/chat/conversations/${conversationId}/handoffs/${handoffId}/login/${step}`,
    body === undefined
      ? { method: "POST", cache: "no-store" }
      : {
          method: "POST",
          headers: { "Content-Type": "application/json" },
          body: JSON.stringify(body),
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
