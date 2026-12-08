import { NextResponse } from "next/server";
import { callContract } from "@/lib/control-plane";
import { errorResponse } from "@/lib/api-response";
import { PUBLIC_ID } from "@fos/admin/lib/quality-api.ts";

/** 관리자. 평가 전용 사용자의 대화 메시지만 연다. 다른 사용자의 대화는 404 다. */
export async function GET(
  _request: Request,
  context: { params: Promise<{ publicId: string }> },
) {
  const { publicId } = await context.params;
  if (!PUBLIC_ID.test(publicId)) {
    return errorResponse(
      "VALIDATION_FAILED",
      "대화 번호 형식이 올바르지 않아요.",
      400,
    );
  }
  const result = await callContract(
    "get",
    "/api/v1/admin/quality/conversations/{publicId}/messages",
    { params: { publicId } },
  );
  return result.ok
    ? NextResponse.json(result.data)
    : errorResponse(result.code, result.message, result.status);
}
