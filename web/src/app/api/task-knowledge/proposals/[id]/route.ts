import { errorResponse } from "@/lib/api-response";
import { callContract } from "@/lib/control-plane";

type Context = { params: Promise<{ id: string }> };

export async function DELETE(_request: Request, context: Context) {
  const { id } = await context.params;
  if (!/^\d+$/.test(id)) {
    return errorResponse(
      "VALIDATION_FAILED",
      "제안 번호가 올바르지 않아요.",
      400,
    );
  }
  const result = await callContract(
    "delete",
    "/api/v1/task-knowledge/proposals/{id}",
    { params: { id } },
  );
  return result.ok
    ? new Response(null, { status: 204 })
    : errorResponse(result.code, result.message, result.status);
}
