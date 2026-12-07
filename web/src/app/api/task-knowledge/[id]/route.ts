import { NextResponse } from "next/server";
import { callControlPlane } from "@/lib/control-plane";
import { readJsonBody } from "@/lib/json-body";
import { errorResponse } from "@/lib/api-response";

type Context = { params: Promise<{ id: string }> };

function invalid() {
  return errorResponse(
    "VALIDATION_FAILED",
    "요령 번호가 올바르지 않아요.",
    400,
  );
}

export async function PATCH(request: Request, context: Context) {
  const { id } = await context.params;
  if (!/^\d+$/.test(id)) return invalid();
  const parsed = await readJsonBody(request);
  if (!parsed.ok) return parsed.response;
  const result = await callControlPlane(`/api/v1/task-knowledge/${id}`, {
    method: "PATCH",
    body: parsed.body,
  });
  if (!result.ok)
    return errorResponse(result.code, result.message, result.status);
  return NextResponse.json(result.data, {
    headers: { "Cache-Control": "no-store" },
  });
}

export async function DELETE(_request: Request, context: Context) {
  const { id } = await context.params;
  if (!/^\d+$/.test(id)) return invalid();
  const result = await callControlPlane(`/api/v1/task-knowledge/${id}`, {
    method: "DELETE",
  });
  if (!result.ok)
    return errorResponse(result.code, result.message, result.status);
  return new NextResponse(null, { status: 204 });
}
