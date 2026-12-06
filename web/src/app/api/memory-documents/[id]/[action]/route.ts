import { NextResponse } from "next/server";
import { errorResponse } from "@/lib/api-response";
import { callContract } from "@/lib/control-plane";
import { readJsonBody } from "@/lib/json-body";

export async function POST(
  request: Request,
  context: { params: Promise<{ id: string; action: string }> },
) {
  const { id, action } = await context.params;
  if (!/^\d+$/.test(id) || (action !== "archive" && action !== "restore"))
    return errorResponse(
      "VALIDATION_FAILED",
      "문서 요청이 올바르지 않아요.",
      400,
    );
  const parsed = await readJsonBody(request);
  if (!parsed.ok) return parsed.response;
  const result = await callContract(
    "post",
    `/api/v1/memory-documents/{id}/${action}`,
    {
      params: { id },
      body: parsed.body,
    },
  );
  return result.ok
    ? NextResponse.json(result.data, {
        headers: { "Cache-Control": "no-store" },
      })
    : errorResponse(result.code, result.message, result.status);
}
