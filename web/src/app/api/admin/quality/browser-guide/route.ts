import { NextResponse } from "next/server";
import { callContract } from "@/lib/control-plane";
import { errorResponse } from "@/lib/api-response";

/** 관리자. 화면 도구를 쓴 실행 가운데 브라우저 공통 요령을 먼저 읽은 실행의 주별 값이다. `weeks` 만 그대로 넘긴다. */
export async function GET(request: Request) {
  const weeks = new URL(request.url).searchParams.get("weeks");
  const validWeeks = weeks && /^\d{1,2}$/.test(weeks) ? weeks : undefined;
  const result = await callContract(
    "get",
    "/api/v1/admin/quality/browser-guide",
    { query: { weeks: validWeeks } },
  );
  return result.ok
    ? NextResponse.json(result.data)
    : errorResponse(result.code, result.message, result.status);
}
