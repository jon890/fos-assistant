import { DEFAULT_THEME_PACK } from "./default-theme-pack.ts";
import { THEME_PACKS, type ThemePackName } from "./generated/theme-packs.ts";

/**
 * 이 기기에서 본 화면 모양을 두는 쿠키다(docs/features/platform/ui-redesign/design.md 의 "첫 화면").
 *
 * <p>팩과 투명도를 쿠키 하나에 담으면 둘을 이어 누를 때 늦게 끝난 응답이 앞의 값을 되돌려서 따로 둔다.
 */
export const THEME_PACK_COOKIE = "theme-pack";
export const TRANSPARENCY_COOKIE = "transparency";

/** 계정에서 온 팩의 이름 뒤에 붙는 표시다. 팩의 이름에는 점이 들지 않는다. */
const FROM_ACCOUNT = ".account";

/** `align` 은 이 기기의 쿠키를 계정과 맞춰야 한다는 뜻이다. */
export type Appearance = {
  themePack: ThemePackName;
  align: boolean;
  reduced: boolean;
};

/** `fromAccount` 가 거짓이면 계정에 저장하기 전에 이 기기에서만 고른 값이다. */
export type ThemePackCookie = { name: string; fromAccount: boolean };

/** 목록에 있는 팩의 이름이면 그 이름을, 아니면 `null` 을 준다. */
export function knownThemePack(name: unknown): ThemePackName | null {
  return THEME_PACKS.find((pack) => pack.name === name)?.name ?? null;
}

export function readThemePackCookie(
  value: string | undefined,
): ThemePackCookie | null {
  if (value === undefined) return null;
  const fromAccount = value.endsWith(FROM_ACCOUNT);
  return {
    name: fromAccount ? value.slice(0, -FROM_ACCOUNT.length) : value,
    fromAccount,
  };
}

export function accountThemePackCookie(name: ThemePackName): string {
  return `${name}${FROM_ACCOUNT}`;
}

/**
 * 계정이 비었을 때 계정으로 옮길 팩이다. 계정에서 온 값은 같은 기기를 쓰는 다른 가족이 고른 것이라 옮기지 않는다.
 */
export function themePackToCarry(
  cookie: ThemePackCookie | null,
): ThemePackName | null {
  return cookie === null || cookie.fromAccount
    ? null
    : knownThemePack(cookie.name);
}

/**
 * 계정과 쿠키의 값으로 첫 화면의 모양을 정한다. 고른 적이 없거나 팩이 목록에서 사라졌으면 기본 팩이다.
 *
 * <p>`account` 는 계정의 팩이고 고른 적이 없으면 `null` 이다. 로그인하지 않았거나 내 정보를 읽지 못했으면 `undefined` 이고,
 * 그때는 쿠키의 팩을 보이고 맞추지 않는다.
 */
export function readAppearance(
  cookie: (name: string) => string | undefined,
  account: string | null | undefined,
): Appearance {
  const saved = readThemePackCookie(cookie(THEME_PACK_COOKIE));
  const name =
    account === undefined ? saved?.name : (account ?? themePackToCarry(saved));
  const themePack = knownThemePack(name) ?? DEFAULT_THEME_PACK;
  return {
    themePack,
    align: account !== undefined && needsAlign(saved, account, themePack),
    reduced: cookie(TRANSPARENCY_COOKIE) === "reduced",
  };
}

function needsAlign(
  saved: ThemePackCookie | null,
  account: string | null,
  shown: ThemePackName,
): boolean {
  if (saved === null) return account !== null;
  return !saved.fromAccount || saved.name !== shown;
}
