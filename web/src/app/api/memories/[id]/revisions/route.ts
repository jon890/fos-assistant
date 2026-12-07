import { NextResponse } from "next/server";
import { errorResponse } from "@/lib/api-response";
import { callContract } from "@/lib/control-plane";

/** 기억 하나의 이력을 오래된 버전부터 읽는다. 지운 버전은 값 없이 지운 때만 온다. */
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
  const result = await callContract("get", "/api/v1/memories/{id}/revisions", {
    params: { id: Number(id) },
  });
  return result.ok
    ? NextResponse.json(result.data, {
        headers: { "Cache-Control": "no-store" },
      })
    : errorResponse(result.code, result.message, result.status);
}
