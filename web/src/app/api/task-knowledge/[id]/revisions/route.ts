import { NextResponse } from "next/server";
import { callContract } from "@/lib/control-plane";
import { errorResponse } from "@/lib/api-response";

export async function GET(
  _request: Request,
  context: { params: Promise<{ id: string }> },
) {
  const { id } = await context.params;
  if (!/^\d+$/.test(id))
    return errorResponse(
      "VALIDATION_FAILED",
      "요령 번호가 올바르지 않아요.",
      400,
    );
  const result = await callContract(
    "get",
    "/api/v1/task-knowledge/{id}/revisions",
    { params: { id } },
  );
  if (!result.ok)
    return errorResponse(result.code, result.message, result.status);
  return NextResponse.json(result.data, {
    headers: { "Cache-Control": "no-store" },
  });
}
