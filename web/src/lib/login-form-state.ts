import {
  shownLoginSite,
  type ClearedValues,
  type LoginCardState,
  type LoginField,
} from "./handoff-login.ts";

export type LoginValues = Partial<Record<LoginField, string>>;

/**
 * 로그인 카드의 칸에 넣던 값과, 그 값을 비울 때 필요한 기록이다. 바꾸는 곳은 이 파일의 함수뿐이다. 새로 받은 카드마다 `receiveCard` 를 한 번 부른다.
 */
export type LoginForm = {
  values: LoginValues;
  /** 값을 넣던 카드의 사이트다. 아직 모르면 null 이다. 제출할 때 이 사이트를 보낸다 */
  site: string | null;
  /** 내기 전에 사이트가 바뀌어 비운 값의 종류와 바뀐 사이트다. 값은 두지 않는다 */
  cleared: ClearedValues | null;
  /**
   * 사람이 고른 간편 로그인으로 가는 중인가. 간편 로그인 단추를 누를 때만 생긴다. 칸과 사이트가 있는 카드를 처음 받으면(계정 화면, 같은 사이트, 다른
   * 사이트 모두), 누르지 못했다는 카드를 받거나 요청이 실패하면, 값을 내거나 화면을 열면 끝난다. 승인처럼 칸이 없는 카드는 가는 길이라 남긴다.
   */
  choosing: boolean;
  /** 마지막으로 반영한 카드다. 같은 카드를 두 번 반영하지 않는다 */
  seen: LoginCardState | null;
};

export const EMPTY_LOGIN_FORM: LoginForm = {
  values: {},
  site: null,
  cleared: null,
  choosing: false,
  seen: null,
};

/** 사람이 카드에서 누른 것이다. `step` 은 승인, 동의, 다시 요청처럼 지금 단계를 잇는 단추다. */
export type LoginPress = "provider" | "step" | "submit" | "screen";

/** 사람이 눌렀다. 비운 안내는 읽은 것으로 보고 지운다. */
export function pressLogin(form: LoginForm, press: LoginPress): LoginForm {
  return {
    ...form,
    cleared: null,
    choosing: press === "provider" || (press === "step" && form.choosing),
  };
}

/** 누른 요청이 실패했다. 그 뒤의 이동은 사람이 고른 것이 아니다. */
export function failLogin(form: LoginForm): LoginForm {
  return { ...form, choosing: false };
}

/**
 * 새로 받은 카드를 반영한다. 칸을 보이는 카드의 사이트가 앞과 달라지면 앞 사이트의 비밀번호와 인증번호가 새 사이트로 가지 않게 아이디만 남기고
 * 비운다. 화면을 읽는 중처럼 칸이 없는 카드와 서버가 주소를 읽지 못해 사이트가 빈 글인 카드는 사이트가 바뀐 것으로 보지 않아, 같은 사이트의
 * 칸이 다시 오면 넣던 값이 남는다.
 *
 * 새 카드가 묻는 칸에 넣던 값을 비웠으면 까닭을 남긴다. 사람이 고른 간편 로그인의 계정 화면이면 앞 사이트의 비밀번호를 계정 칸에 넣으라는 말로
 * 읽히므로 남기지 않는다. 카드가 비운 칸을 더 묻지 않으면 까닭도 지운다. 화면을 읽는 중이면 곧 칸이 오므로 남긴다.
 */
export function receiveCard(form: LoginForm, card: LoginCardState): LoginForm {
  const site = card.fields.length > 0 ? shownLoginSite(card) || null : null;
  const moved = site !== null && form.site !== null && site !== form.site;
  const chosen = form.choosing && card.provider !== null;
  const cleared =
    (moved && !chosen ? clearedBy(form.values, card, site) : null) ??
    form.cleared;
  return {
    values: moved ? { username: form.values.username } : form.values,
    site: site ?? form.site,
    cleared:
      cleared !== null &&
      (card.step === "JUDGING" || asksCleared(card, cleared.kind))
        ? cleared
        : null,
    choosing: form.choosing && site === null && !card.unpressed,
    seen: card,
  };
}

/** 새 카드가 묻는 칸 가운데 아이디 밖에 넣던 값이 있으면 그 종류다. 묻지 않는 칸에 남은 앞 단계의 값은 보지 않는다. */
function clearedBy(
  values: LoginValues,
  card: LoginCardState,
  site: string,
): ClearedValues | null {
  const lost = card.fields.filter(
    (field) => field !== "username" && values[field],
  );
  if (lost.length === 0) return null;
  return { kind: lost.includes("password") ? "password" : "input", site };
}

/** 비운 종류의 칸을 카드가 아직 묻는가. 기억한 간편 로그인이 있는 카드는 칸을 숨기고, 저장할지 묻는 카드(`reenter`)는 이미 로그인이 끝나 다시 로그인하라고 하지 않는다. */
function asksCleared(
  card: LoginCardState,
  kind: ClearedValues["kind"],
): boolean {
  if (card.method !== null || card.notice === "reenter") return false;
  return kind === "password"
    ? card.fields.includes("password")
    : card.fields.some((field) => field !== "username" && field !== "password");
}
