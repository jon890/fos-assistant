import { NextResponse } from "next/server";
import { errorResponse } from "@/lib/api-response";
import { withAppearanceCookie } from "@/lib/appearance-cookie";
import { readJsonBody } from "@/lib/json-body";
import { TRANSPARENCY_COOKIE } from "@/themes/appearance";

/** 이 기기에서 투명도를 줄일지 저장한다. */
export async function PUT(request: Request) {
  const parsed = await readJsonBody(request);
  if (!parsed.ok) return parsed.response;
  const { reduced } = parsed.body;
  if (typeof reduced !== "boolean")
    return errorResponse(
      "VALIDATION_FAILED",
      "요청 내용이 올바르지 않아요.",
      400,
    );
  return withAppearanceCookie(
    new NextResponse(null, { status: 204 }),
    TRANSPARENCY_COOKIE,
    reduced ? "reduced" : "normal",
  );
}
