import { NextResponse } from "next/server";
import { callContract } from "@/lib/control-plane";
import { errorResponse } from "@/lib/api-response";

/** 관리자. 서버가 거절한 플러그인 도구와 화면 도구의 호출을 이유와 도구로 센 값이다. `days` 만 그대로 넘긴다. */
export async function GET(request: Request) {
  const days = new URL(request.url).searchParams.get("days");
  const validDays = days && /^\d{1,2}$/.test(days) ? days : undefined;
  const result = await callContract(
    "get",
    "/api/v1/admin/quality/tool-denials",
    { query: { days: validDays } },
  );
  return result.ok
    ? NextResponse.json(result.data)
    : errorResponse(result.code, result.message, result.status);
}
