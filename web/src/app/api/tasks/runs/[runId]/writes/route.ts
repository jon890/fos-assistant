import { NextResponse } from "next/server";
import { callContract } from "@/lib/control-plane";
import { isPublicId } from "@/lib/conversation-id";
import { errorResponse } from "@/lib/api-response";

type RouteContext = { params: Promise<{ runId: string }> };

/** 발화 하나가 바깥 서비스에 한 일이다. 남의 발화인지는 Control Plane 이 본다. */
export async function GET(_request: Request, context: RouteContext) {
  const { runId } = await context.params;
  if (!isPublicId(runId)) {
    return errorResponse(
      "VALIDATION_FAILED",
      "실행 주소가 올바르지 않아요.",
      400,
    );
  }
  const result = await callContract(
    "get",
    "/api/v1/tasks/runs/{runId}/writes",
    { params: { runId } },
  );
  if (!result.ok) {
    return errorResponse(result.code, result.message, result.status);
  }
  return NextResponse.json(result.data);
}
