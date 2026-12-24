/*
 * 로그인 카드 응답 가운데 간편 로그인 선택지, 2단계 인증 요청 단추, 그림 글자 칸의 모양과 검사다. 카드 상태 검사(`handoff-login.ts`)가 쓴다.
 * 계약은 `docs/features/browser/in-chat-login/design.md` 의 「PR8 단계와 카드」, 「PR8b 카드가 받는 단계 넓히기」 가 갖는다.
 */

/** 카드 단추와 간편 로그인 선택지 번호의 모양이다. */
const CHOICE_ID_PATTERN = /^[0-9a-f]{8,64}$/;
/** 간편 로그인 단추 글과 이름의 글자 상한이다. Control Plane 의 상한과 같다. */
const CHOICE_LENGTH = 40;
/** 인증번호 요청 단추 글의 글자 상한이다. Control Plane 이 요소 글을 자르는 길이와 같다. */
const REQUEST_LABEL_LENGTH = 80;
/** 로그인 카드에서 쓰는 서버 PNG의 주소 모양이다. */
const PNG_DATA_URI_PATTERN = /^data:image\/png;base64,[A-Za-z0-9+/]+={0,2}$/;
/** 그림 data URL 의 글자 상한이다. Control Plane 의 상한(base64 200,000 자)에 머리를 더한 길이다. */
const CAPTCHA_IMAGE_LENGTH = 200_022;
/** 보안 질문 글의 글자 상한이다. Control Plane 이 화면 글을 자르는 길이와 같다. */
const QUESTION_LENGTH = 200;

const isText = (value: unknown, max: number): value is string =>
  typeof value === "string" && value.length > 0 && value.length <= max;

export function isLoginPngDataUri(
  value: unknown,
  maxLength: number,
): value is string {
  return (
    typeof value === "string" &&
    value.length <= maxLength &&
    PNG_DATA_URI_PATTERN.test(value)
  );
}

/**
 * 간편 로그인 선택지다. `id` 는 그 문서와 단추에 묶인 번호이고 고르면 이 번호만 보낸다. `name` 은 판단이 고른 제공자 이름, `label` 은 화면의
 * 단추 글이다(설계 「PR8 단계와 카드」 의 2026-12-06 개정).
 */
export type LoginChoice = {
  id: string;
  name: string;
  label: string;
  /** 제공자의 등록 도메인이다. 카드가 이 도메인으로 로고를 찾는다. 서버가 정하지 못했으면 `null` 이다 */
  site: string | null;
};

/** 2단계 인증의 인증번호 요청 단추다. 서버가 이미 누른 단추는 `resend` 가 참이라 "다시 보내기" 로 보인다. */
export type LoginCodeRequest = {
  id: string;
  label: string;
  resend: boolean;
};

/** 그림 글자 보안문자의 그림이다. `image` 는 서버가 잘라 낸 PNG data URL 이고, `refresh` 는 "다른 그림" 단추 번호다. */
export type LoginCaptcha = {
  image: string;
  refresh: string | null;
};

/** 제공자의 정보 제공 동의 안내다. `items` 는 알려 줄 정보의 화면 글, `allow` 는 "동의하고 계속" 이 보낼 허용 단추 번호이고 계정 고르기 화면이면 `null` 이다. */
export type LoginConsent = {
  items: string[];
  allow: string | null;
};

/** 계정 고르기 화면의 계정 항목이다. `texts` 는 항목 안 글 덩어리(이름, 이메일 등)이고 고르면 `id` 를 보낸다. */
export type LoginAccount = {
  id: string;
  texts: string[];
};

/** 글 목록이 계약 안인가. 각 글은 화면 글 덩어리 상한(200자)까지다. */
const isTexts = (value: unknown, max: number): value is string[] =>
  Array.isArray(value) &&
  value.length <= max &&
  value.every((text) => isText(text, QUESTION_LENGTH));

/** 동의 안내의 모양을 본다. 없으면 `null`, 계약 밖이면 `undefined` 다. */
function safeConsent(value: unknown): LoginConsent | null | undefined {
  if (value === undefined || value === null) return null;
  if (typeof value !== "object") return undefined;
  const { items } = value as Record<string, unknown>;
  const allow = (value as Record<string, unknown>).allow ?? null;
  if (
    !isTexts(items, 10) ||
    (allow !== null &&
      (typeof allow !== "string" || !CHOICE_ID_PATTERN.test(allow)))
  )
    return undefined;
  return { items: [...items], allow: allow as string | null };
}

/** 계정 항목 하나가 계약 안인가. */
function isAccount(value: unknown): value is LoginAccount {
  if (typeof value !== "object" || value === null) return false;
  const { id, texts } = value as Record<string, unknown>;
  return (
    typeof id === "string" &&
    CHOICE_ID_PATTERN.test(id) &&
    isTexts(texts, 3) &&
    texts.length > 0
  );
}

/** 간편 로그인 선택지 하나가 계약 안인가. 이름은 판단이 고른 제공자 사이트의 이름표라 단추 글 안에 없어도 된다. */
function isLoginChoice(value: unknown): value is LoginChoice {
  if (typeof value !== "object" || value === null) return false;
  const { id, name, label, site } = value as Record<string, unknown>;
  return (
    typeof id === "string" &&
    CHOICE_ID_PATTERN.test(id) &&
    isText(name, CHOICE_LENGTH) &&
    isText(label, CHOICE_LENGTH) &&
    (site === undefined || site === null || isText(site, 253))
  );
}

/** 인증번호 요청 단추 하나가 계약 안인가. */
function isCodeRequest(value: unknown): value is LoginCodeRequest {
  if (typeof value !== "object" || value === null) return false;
  const { id, label, resend } = value as Record<string, unknown>;
  return (
    typeof id === "string" &&
    CHOICE_ID_PATTERN.test(id) &&
    isText(label, REQUEST_LABEL_LENGTH) &&
    typeof resend === "boolean"
  );
}

/** 그림 글자 칸의 모양을 본다. 없으면 `null`, 계약 밖이면 `undefined` 다. */
function safeCaptcha(value: unknown): LoginCaptcha | null | undefined {
  if (value === undefined || value === null) return null;
  if (typeof value !== "object") return undefined;
  const { image } = value as Record<string, unknown>;
  const refresh = (value as Record<string, unknown>).refresh ?? null;
  if (
    !isLoginPngDataUri(image, CAPTCHA_IMAGE_LENGTH) ||
    (refresh !== null &&
      (typeof refresh !== "string" || !CHOICE_ID_PATTERN.test(refresh)))
  )
    return undefined;
  return { image, refresh: refresh as string | null };
}

const choice = ({ id, name, label, site }: LoginChoice): LoginChoice => ({
  id,
  name,
  label,
  site: site ?? null,
});

/** 카드 상태 가운데 간편 로그인 선택지와 2단계 인증, 보안 질문, 그림 글자, 동의와 계정 고르기의 칸이다. */
export type LoginStepParts = {
  providers: LoginChoice[];
  method: LoginChoice | null;
  codeRequests: LoginCodeRequest[];
  question: string | null;
  captcha: LoginCaptcha | null;
  consent: LoginConsent | null;
  accounts: LoginAccount[];
};

/** 응답의 그 칸들을 검사한다. 빠진 칸은 빈 목록과 `null` 이고, 하나라도 계약 밖이면 `null` 이다. */
export function safeStepParts(
  row: Record<string, unknown>,
): LoginStepParts | null {
  const providers = row.providers ?? [];
  const method = row.method ?? null;
  const codeRequests = row.codeRequests ?? [];
  const question = row.question ?? null;
  const captcha = safeCaptcha(row.captcha);
  const consent = safeConsent(row.consent);
  const accounts = row.accounts ?? [];
  if (
    captcha === undefined ||
    consent === undefined ||
    !Array.isArray(accounts) ||
    accounts.length > 8 ||
    !accounts.every(isAccount) ||
    (method !== null && !isLoginChoice(method)) ||
    !Array.isArray(providers) ||
    providers.length > 5 ||
    !providers.every(isLoginChoice) ||
    !Array.isArray(codeRequests) ||
    codeRequests.length > 3 ||
    !codeRequests.every(isCodeRequest) ||
    (question !== null && !isText(question, QUESTION_LENGTH))
  )
    return null;
  return {
    providers: (providers as LoginChoice[]).map(choice),
    method: method === null ? null : choice(method),
    codeRequests: (codeRequests as LoginCodeRequest[]).map(
      ({ id, label, resend }) => ({ id, label, resend }),
    ),
    question: question as string | null,
    captcha,
    consent,
    accounts: (accounts as LoginAccount[]).map(({ id, texts }) => ({
      id,
      texts: [...texts],
    })),
  };
}
