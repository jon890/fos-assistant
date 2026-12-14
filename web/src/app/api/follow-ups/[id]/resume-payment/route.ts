import { NextResponse } from "next/server";
import { callContract } from "@/lib/control-plane";
import { errorResponse } from "@/lib/api-response";
import { isPublicId } from "@/lib/conversation-id";

/** 결제 할 일의 「지금 하기」 다. 본문이 없고 성공하면 본문 없이 204 다(payment-handoff 설계 「화면(PR3)」). */
export async function POST(
  _request: Request,
  context: { params: Promise<{ id: string }> },
) {
  const { id } = await context.params;
  if (!isPublicId(id))
    return errorResponse(
      "VALIDATION_FAILED",
      "할 일 식별자가 올바르지 않아요.",
      400,
    );
  const result = await callContract(
    "post",
    "/api/v1/follow-ups/{id}/resume-payment",
    { params: { id } },
  );
  return result.ok
    ? new NextResponse(null, { status: 204 })
    : errorResponse(result.code, result.message, result.status);
}
