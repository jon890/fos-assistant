import { NextResponse } from "next/server";
import { errorResponse } from "@/lib/api-response";
import { callContract } from "@/lib/control-plane";

/** 고친 기억 기록의 고치기 전과 뒤 본문을 읽는다. 화면이 「바뀐 곳 보기」 를 누를 때만 부른다. */
export async function GET(
  _request: Request,
  context: { params: Promise<{ id: string }> },
) {
  const { id } = await context.params;
  if (!/^\d+$/.test(id))
    return errorResponse(
      "VALIDATION_FAILED",
      "기억 번호가 올바르지 않아요.",
      400,
    );
  const result = await callContract(
    "get",
    "/api/v1/memory-captures/{id}/changes",
    { params: { id } },
  );
  return result.ok
    ? NextResponse.json(result.data)
    : errorResponse(result.code, result.message, result.status);
}
