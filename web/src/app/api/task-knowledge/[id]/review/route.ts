import { errorResponse } from "@/lib/api-response";
import { callContract } from "@/lib/control-plane";
import { readJsonBody } from "@/lib/json-body";

type Context = { params: Promise<{ id: string }> };

export async function POST(request: Request, context: Context) {
  const { id } = await context.params;
  if (!/^\d+$/.test(id)) {
    return errorResponse(
      "VALIDATION_FAILED",
      "요령 번호가 올바르지 않아요.",
      400,
    );
  }
  const parsed = await readJsonBody(request);
  if (!parsed.ok) return parsed.response;
  const result = await callContract(
    "post",
    "/api/v1/task-knowledge/{id}/review",
    { params: { id }, body: parsed.body },
  );
  return result.ok
    ? new Response(null, { status: 204 })
    : errorResponse(result.code, result.message, result.status);
}
