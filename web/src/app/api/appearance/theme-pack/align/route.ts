import { cookies } from "next/headers";
import { NextResponse } from "next/server";
import { errorResponse } from "@/lib/api-response";
import { withAppearanceCookie } from "@/lib/appearance-cookie";
import { callContract } from "@/lib/control-plane";
import { rejectCrossOrigin } from "@/lib/same-origin";
import {
  accountThemePackCookie,
  knownThemePack,
  readThemePackCookie,
  THEME_PACK_COOKIE,
  themePackToCarry,
} from "@/themes/appearance";
import { DEFAULT_THEME_PACK } from "@/themes/default-theme-pack";

/**
 * 계정의 팩을 읽는다. 계정이 비었고 이 기기에서만 고른 팩이 있으면 그것을 계정에 저장한다. 그 사이 다른 기기가 먼저 저장했으면
 * 그 값이 돌아온다.
 */
async function readOrCarry() {
  const me = await callContract("get", "/api/v1/me");
  if (!me.ok || me.data.themePack !== null) return me;
  const saved = (await cookies()).get(THEME_PACK_COOKIE)?.value;
  const themePack = themePackToCarry(readThemePackCookie(saved));
  if (themePack === null) return me;
  return callContract("put", "/api/v1/me/theme-pack", {
    body: { themePack, onlyIfUnset: true },
  });
}

/**
 * 이 기기의 쿠키를 계정에 맞추고 보일 팩을 준다(docs/features/platform/ui-redesign/design.md 의 "실패와 일관성").
 *
 * <p>계정의 팩이 비었거나 목록에 없으면 기본 팩이고, 계정은 그대로 둔다. 쿠키에는 늘 계정에서 온 값으로 표시해 두 번 옮기지 않는다.
 */
export async function POST(request: Request) {
  const rejected = rejectCrossOrigin(request);
  if (rejected) return rejected;
  let account;
  try {
    account = await readOrCarry();
  } catch {
    return errorResponse("INTERNAL_ERROR", "맞추지 못했어요.", 502);
  }
  if (!account.ok)
    return errorResponse(account.code, account.message, account.status);
  const themePack =
    knownThemePack(account.data.themePack) ?? DEFAULT_THEME_PACK;
  return withAppearanceCookie(
    NextResponse.json({ themePack }),
    THEME_PACK_COOKIE,
    accountThemePackCookie(themePack),
  );
}
