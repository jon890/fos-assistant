import { errorResponse } from "@/lib/api-response";
import { callControlPlane } from "@/lib/control-plane";
import { readJsonBody } from "@/lib/json-body";

type Context = { params: Promise<{ site: string }> };

export async function POST(request: Request, context: Context) {
  const { site } = await context.params;
  const query = new URL(request.url).searchParams;
  const file = query.get("path");
  if (!/^[a-z0-9][a-z0-9-]{0,63}$/.test(site) || !file) {
    return errorResponse(
      "VALIDATION_FAILED",
      "사이트와 파일을 골라 주세요.",
      400,
    );
  }
  const parsed = await readJsonBody(request);
  if (!parsed.ok) return parsed.response;
  const result = await callControlPlane(
    `/api/v1/admin/task-knowledge/playbooks/${site}/review?${new URLSearchParams({ path: file })}`,
    { method: "POST", body: parsed.body },
  );
  return result.ok
    ? new Response(null, { status: 204 })
    : errorResponse(result.code, result.message, result.status);
}
