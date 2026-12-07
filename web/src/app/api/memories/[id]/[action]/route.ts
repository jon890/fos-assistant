import { NextResponse } from "next/server";
import { errorResponse } from "@/lib/api-response";
import { callContract } from "@/lib/control-plane";

/** 주인의 주제 문서를 보관하거나 되살린다. 제목, 요약, 본문과 출처 표시는 그대로다. */
export async function POST(
  _request: Request,
  context: { params: Promise<{ id: string; action: string }> },
) {
  const { id, action } = await context.params;
  if (!/^\d+$/.test(id) || (action !== "archive" && action !== "restore"))
    return errorResponse(
      "VALIDATION_FAILED",
      "기억 요청이 올바르지 않아요.",
      400,
    );
  const result = await callContract(
    "post",
    action === "archive"
      ? "/api/v1/memories/{id}/archive"
      : "/api/v1/memories/{id}/restore",
    { params: { id: Number(id) } },
  );
  return result.ok
    ? NextResponse.json(result.data, {
        headers: { "Cache-Control": "no-store" },
      })
    : errorResponse(result.code, result.message, result.status);
}
