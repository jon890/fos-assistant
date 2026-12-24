import { errorResponse } from "@/lib/api-response";
import { appearanceSaved } from "@/lib/appearance-cookie";
import { readJsonBody } from "@/lib/json-body";
import { knownThemePack, THEME_PACK_COOKIE } from "@/themes/appearance";

/** 이 기기에서 쓸 테마 팩을 저장한다. */
export async function PUT(request: Request) {
  const parsed = await readJsonBody(request);
  if (!parsed.ok) return parsed.response;
  const themePack = knownThemePack(parsed.body.themePack);
  if (themePack === null)
    return errorResponse("VALIDATION_FAILED", "고를 수 없는 모양이에요.", 400);
  return appearanceSaved(THEME_PACK_COOKIE, themePack);
}
