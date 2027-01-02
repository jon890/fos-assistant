import {
  shownLoginSite,
  type ClearedKind,
  type LoginCardState,
  type LoginField,
} from "./handoff-login.ts";

export type LoginValues = Partial<Record<LoginField, string>>;

/** 첫 아이디 화면에서만 비밀번호를 미리 넣을 수 있다. 비밀번호 없이 진행할 수도 있다. */
export function optionalPassword(card: LoginCardState | null): boolean {
  return card?.step === "USERNAME" && card.fields.includes("username");
}

/** 안내된 필수 칸을 모두 입력했는지 검사한다. 선택 칸은 공란이어도 된다. */
export function loginValuesReady(
  card: LoginCardState | null,
  values: LoginValues,
): boolean {
  return (
    card !== null &&
    card.fields.length > 0 &&
    card.fields.every(
      (field) =>
        (field === "password" && optionalPassword(card)) ||
        Boolean(values[field]),
    )
  );
}

/** 선택 비밀번호를 쓰지 않았으면 빈 값 자체를 전송하지 않는다. */
export function submittedLoginValues(
  card: LoginCardState,
  values: LoginValues,
): LoginValues {
  return Object.fromEntries(
    card.fields
      .filter(
        (field) =>
          !(field === "password" && optionalPassword(card) && !values[field]),
      )
      .map((field) => [field, values[field] ?? ""]),
  );
}

/** 로그인 카드의 칸에 넣던 값과, 그 값을 비울 때 필요한 기록이다. 새로 받은 카드마다 `receiveCard` 를 한 번 부른다. */
export type LoginForm = {
  values: LoginValues;
  /** 값을 넣던 카드의 사이트다. 아직 모르면 null 이다. 제출할 때 이 사이트를 보낸다 */
  site: string | null;
  /** 내기 전에 사이트가 바뀌어 비운 것의 종류다. 다음 제출이나 누르기, 화면 열기까지 둔다 */
  cleared: ClearedKind | null;
  /** 마지막으로 반영한 카드다. 같은 카드를 두 번 반영하지 않는다 */
  seen: LoginCardState | null;
};

export const EMPTY_LOGIN_FORM: LoginForm = {
  values: {},
  site: null,
  cleared: null,
  seen: null,
};

/**
 * 새로 받은 카드를 반영한다. 칸을 보이는 카드의 사이트가 앞과 달라지면 앞 사이트의 비밀번호와 인증번호가 새 사이트로 가지 않게 아이디만 남기고
 * 비운다. 화면을 읽는 중처럼 칸이 없는 카드와 서버가 주소를 읽지 못해 사이트가 빈 글인 카드는 사이트가 바뀐 것으로 보지 않아, 같은 사이트의
 * 칸이 다시 오면 넣던 값이 남는다.
 *
 * 새 카드가 묻는 칸에 넣던 값을 비웠으면 언제나 종류를 남긴다. 사람이 고른 이동인지는 보지 않는다. 그것을 가려 안내를 숨기면 빠지는 경우가
 * 생긴다. 카드가 비운 칸을 더 묻지 않으면 종류도 지운다. 화면을 읽는 중이면 곧 칸이 오므로 남긴다.
 */
export function receiveCard(form: LoginForm, card: LoginCardState): LoginForm {
  const site = card.fields.length > 0 ? shownLoginSite(card) || null : null;
  const moved = site !== null && form.site !== null && site !== form.site;
  const cleared =
    (moved ? clearedKind(form.values, card) : null) ?? form.cleared;
  return {
    values: moved ? { username: form.values.username } : form.values,
    site: site ?? form.site,
    cleared:
      cleared !== null &&
      (card.step === "JUDGING" || askedKinds(card).includes(cleared))
        ? cleared
        : null,
    seen: card,
  };
}

const KIND_FIELDS: readonly [ClearedKind, readonly LoginField[]][] = [
  ["password", ["password"]],
  ["code", ["code"]],
  ["answer", ["answer", "captcha"]],
];

/** 새 카드가 묻는 칸에 넣던 값의 종류다. 여럿이면 비밀번호가 먼저다. 묻지 않는 칸에 남은 앞 단계의 값은 보지 않는다. */
function clearedKind(
  values: LoginValues,
  card: LoginCardState,
): ClearedKind | null {
  const lost = card.fields.filter((field) => values[field]);
  return (
    KIND_FIELDS.find(([, fields]) =>
      fields.some((field) => lost.includes(field)),
    )?.[0] ?? null
  );
}

/** 카드가 묻는 칸의 종류다. 기억한 간편 로그인이 있는 카드는 칸을 숨기고, 저장할지 묻는 카드(`reenter`)는 이미 로그인이 끝나 넣던 값의 안내를 하지 않는다. */
function askedKinds(card: LoginCardState): ClearedKind[] {
  if (card.method !== null || card.notice === "reenter") return [];
  return KIND_FIELDS.filter(([, fields]) =>
    fields.some((field) => card.fields.includes(field)),
  ).map(([kind]) => kind);
}
