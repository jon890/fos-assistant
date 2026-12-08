import { errorResponse } from "@/lib/api-response";
import { requestContract } from "@/lib/control-plane";
import { readJsonBody } from "@/lib/json-body";

type Context = { params: Promise<{ id: string; action: string }> };

export async function POST(request: Request, context: Context) {
  const { id, action } = await context.params;
  if (!/^\d+$/.test(id) || (action !== "accept" && action !== "reject")) {
    return errorResponse(
      "VALIDATION_FAILED",
      "제안과 처리 방법을 확인해 주세요.",
      400,
    );
  }
  const parsed = await readJsonBody(request);
  if (!parsed.ok) return parsed.response;
  const result = await requestContract(
    "post",
    `/api/v1/admin/task-knowledge/proposals/{id}/${action}`,
    { params: { id }, body: parsed.body },
  );
  if (!result.ok)
    return errorResponse(result.code, result.message, result.status);
  const response = result.response;
  if (response.status === 204) return new Response(null, { status: 204 });
  return new Response(response.body, {
    status: response.status,
    headers: {
      "Content-Type": "application/json",
      "Cache-Control": "no-store",
    },
  });
}
