import { NextResponse } from "next/server";
import { callContract } from "@/lib/control-plane";
import { errorResponse } from "@/lib/api-response";
import { PUBLIC_ID } from "@fos/admin/lib/quality-api.ts";

/** 관리자. 시작 번호가 접수한 평가를 조회하기만 한다. */
export async function GET(
  _request: Request,
  context: { params: Promise<{ requestId: string }> },
) {
  const { requestId } = await context.params;
  if (!PUBLIC_ID.test(requestId)) {
    return errorResponse(
      "VALIDATION_FAILED",
      "평가 요청 번호 형식이 올바르지 않아요.",
      400,
    );
  }
  const result = await callContract(
    "get",
    "/api/v1/admin/quality/eval-start-receipts/{requestId}",
    {
      params: { requestId },
    },
  );
  return result.ok
    ? NextResponse.json(result.data)
    : errorResponse(result.code, result.message, result.status);
}
