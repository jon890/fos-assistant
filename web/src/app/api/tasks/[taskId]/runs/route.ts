import { NextResponse } from "next/server";
import { callContract } from "@/lib/control-plane";
import { isPublicId } from "@/lib/conversation-id";
import { errorResponse } from "@/lib/api-response";

type RouteContext = { params: Promise<{ taskId: string }> };

/** 작업의 최근 실행이다. `limit` 만 Control Plane 에 넘긴다. */
export async function GET(request: Request, context: RouteContext) {
  const { taskId } = await context.params;
  if (!isPublicId(taskId)) {
    return errorResponse(
      "VALIDATION_FAILED",
      "작업 주소가 올바르지 않아요.",
      400,
    );
  }
  const limit = new URL(request.url).searchParams.get("limit");
  const result = await callContract("get", "/api/v1/tasks/{taskId}/runs", {
    params: { taskId },
    query: { limit: limit ?? undefined },
  });
  if (!result.ok) {
    return errorResponse(result.code, result.message, result.status);
  }
  return NextResponse.json(result.data);
}

/** 예정 시각을 기다리지 않고 한 번 돌린다. 시작했는지만 답하고 끝나기를 기다리지 않는다. */
export async function POST(_request: Request, context: RouteContext) {
  const { taskId } = await context.params;
  if (!isPublicId(taskId)) {
    return errorResponse(
      "VALIDATION_FAILED",
      "작업 주소가 올바르지 않아요.",
      400,
    );
  }
  const result = await callContract("post", "/api/v1/tasks/{taskId}/runs", {
    params: { taskId },
  });
  if (!result.ok) {
    return errorResponse(result.code, result.message, result.status);
  }
  return NextResponse.json(result.data, { status: result.status });
}
