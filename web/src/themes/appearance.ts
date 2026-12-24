import { DEFAULT_THEME_PACK } from "./default-theme-pack.ts";
import { THEME_PACKS, type ThemePackName } from "./generated/theme-packs.ts";

/**
 * 이 기기에서 고른 화면 모양을 두는 쿠키다(docs/features/platform/ui-redesign/design.md 의 "첫 화면").
 *
 * <p>팩과 투명도를 쿠키 하나에 담으면 둘을 이어 누를 때 늦게 끝난 응답이 앞의 값을 되돌려서 따로 둔다.
 */
export const THEME_PACK_COOKIE = "theme-pack";
export const TRANSPARENCY_COOKIE = "transparency";

export type Appearance = { themePack: ThemePackName; reduced: boolean };

/** 목록에 있는 팩의 이름이면 그 이름을, 아니면 `null` 을 준다. */
export function knownThemePack(name: unknown): ThemePackName | null {
  return THEME_PACKS.find((pack) => pack.name === name)?.name ?? null;
}

/** 쿠키의 값으로 첫 화면의 모양을 정한다. 고른 적이 없거나 팩이 목록에서 사라졌으면 기본 팩이다. */
export function readAppearance(
  cookie: (name: string) => string | undefined,
): Appearance {
  return {
    themePack: knownThemePack(cookie(THEME_PACK_COOKIE)) ?? DEFAULT_THEME_PACK,
    reduced: cookie(TRANSPARENCY_COOKIE) === "reduced",
  };
}
