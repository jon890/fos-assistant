import { NextResponse } from "next/server";
import { callControlPlane } from "@/lib/control-plane";
import { errorResponse } from "@/lib/api-response";

const DAY = /^\d{4}-\d{2}-\d{2}$/;

/**
 * 「할 일」 보드의 완료 열이다. 인자가 없으면 오늘을 포함한 최근 7일, `before` 가 있으면 그 날 앞 7일이다. 기간과 줄은 서버가 정한다
 * (docs/features/agent/work-tree/design.md 의 「완료 열 넓히기(PR1)」).
 */
export async function GET(request: Request) {
  const before = new URL(request.url).searchParams.get("before");
  if (before !== null && !DAY.test(before))
    return errorResponse("VALIDATION_FAILED", "날짜가 올바르지 않아요.", 400);
  const result = await callControlPlane(
    before === null
      ? "/api/v1/finished-work"
      : `/api/v1/finished-work?before=${before}`,
  );
  return result.ok
    ? NextResponse.json(result.data)
    : errorResponse(result.code, result.message, result.status);
}
