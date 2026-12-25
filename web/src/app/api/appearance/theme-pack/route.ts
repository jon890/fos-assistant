import { NextResponse } from "next/server";
import { errorResponse } from "@/lib/api-response";
import { withAppearanceCookie } from "@/lib/appearance-cookie";
import { callContract } from "@/lib/control-plane";
import { readJsonBody } from "@/lib/json-body";
import {
  accountThemePackCookie,
  knownThemePack,
  THEME_PACK_COOKIE,
} from "@/themes/appearance";

/** 고른 테마 팩을 계정에 저장하고, 저장한 뒤에만 이 기기의 쿠키를 쓴다. */
export async function PUT(request: Request) {
  const parsed = await readJsonBody(request);
  if (!parsed.ok) return parsed.response;
  const themePack = knownThemePack(parsed.body.themePack);
  if (themePack === null)
    return errorResponse("VALIDATION_FAILED", "고를 수 없는 모양이에요.", 400);
  let saved;
  try {
    saved = await callContract("put", "/api/v1/me/theme-pack", {
      body: { themePack },
    });
  } catch {
    // 답을 받지 못해 저장됐는지 모른다. 화면은 5xx 를 받으면 계정의 값을 다시 읽는다.
    return errorResponse("INTERNAL_ERROR", "저장하지 못했어요.", 502);
  }
  if (!saved.ok) return errorResponse(saved.code, saved.message, saved.status);
  return withAppearanceCookie(
    new NextResponse(null, { status: 204 }),
    THEME_PACK_COOKIE,
    accountThemePackCookie(themePack),
  );
}
