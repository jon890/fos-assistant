import { NextResponse } from "next/server";
import { errorResponse } from "@/lib/api-response";
import { PREVIEW_SCOPES } from "@fos/admin/lib/shared-instructions-api.ts";
import { callContract } from "@/lib/control-plane";

/** 관리자. 실행 종류 하나에 들어가는 공통 지침 전체 글과 글자 수다. `scope` 는 세 실행 종류 가운데 하나다. */
export async function GET(request: Request) {
  const scope = new URL(request.url).searchParams.get("scope");
  if (scope === null || !PREVIEW_SCOPES.some((item) => item.code === scope)) {
    return errorResponse(
      "VALIDATION_FAILED",
      "실행 종류가 올바르지 않아요.",
      400,
    );
  }
  const result = await callContract(
    "get",
    "/api/v1/admin/shared-instructions/preview",
    {
      query: { scope },
    },
  );
  return result.ok
    ? NextResponse.json(result.data, { status: result.status })
    : errorResponse(result.code, result.message, result.status);
}
