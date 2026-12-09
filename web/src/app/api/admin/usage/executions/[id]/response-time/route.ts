import { NextResponse } from "next/server";
import { callContract } from "@/lib/control-plane";
import { errorResponse } from "@/lib/api-response";

const ID = /^[1-9][0-9]*$/;

/** 관리자. 자기 실행 하나의 준비 시간 칸과 session 별 모델 왕복을 읽는다. 남의 실행은 404 다. */
export async function GET(
  _request: Request,
  context: { params: Promise<{ id: string }> },
) {
  const { id } = await context.params;
  if (!ID.test(id)) {
    return errorResponse(
      "VALIDATION_FAILED",
      "실행 번호 형식이 올바르지 않아요.",
      400,
    );
  }
  const result = await callContract(
    "get",
    "/api/v1/admin/usage/executions/{executionId}/response-time",
    { params: { executionId: id } },
  );
  return result.ok
    ? NextResponse.json(result.data)
    : errorResponse(result.code, result.message, result.status);
}
