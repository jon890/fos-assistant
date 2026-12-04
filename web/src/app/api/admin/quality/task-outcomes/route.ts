import { NextResponse } from "next/server";
import { callControlPlane } from "@/lib/control-plane";
import { errorResponse } from "@/lib/api-response";

/** 관리자. 사 달라고 맡긴 구매 일의 주별 판정이다. `weeks` 만 그대로 넘긴다. */
export async function GET(request: Request) {
  const weeks = new URL(request.url).searchParams.get("weeks");
  const query = weeks && /^\d{1,2}$/.test(weeks) ? `?weeks=${weeks}` : "";
  const result = await callControlPlane(
    `/api/v1/admin/quality/task-outcomes${query}`,
  );
  return result.ok
    ? NextResponse.json(result.data)
    : errorResponse(result.code, result.message, result.status);
}
