import { errorResponse } from "@/lib/api-response";
import { callControlPlane } from "@/lib/control-plane";

type Context = { params: Promise<{ id: string }> };

export async function POST(_request: Request, context: Context) {
  const { id } = await context.params;
  if (!/^\d+$/.test(id)) {
    return errorResponse(
      "VALIDATION_FAILED",
      "요령 번호가 올바르지 않아요.",
      400,
    );
  }
  const result = await callControlPlane(
    `/api/v1/task-knowledge/${id}/propose`,
    {
      method: "POST",
    },
  );
  return result.ok
    ? new Response(null, { status: 204 })
    : errorResponse(result.code, result.message, result.status);
}
