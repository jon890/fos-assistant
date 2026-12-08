import { errorResponse } from "@/lib/api-response";
import { requestContract } from "@/lib/control-plane";
import { readJsonBody } from "@/lib/json-body";

type Context = { params: Promise<{ site: string }> };

async function forward(request: Request, context: Context) {
  const { site } = await context.params;
  const path = new URL(request.url).searchParams.get("path");
  if (!/^[a-z0-9][a-z0-9-]{0,63}$/.test(site) || !path) {
    return errorResponse(
      "VALIDATION_FAILED",
      "사이트와 파일을 골라 주세요.",
      400,
    );
  }
  let body: unknown;
  if (request.method !== "GET") {
    const parsed = await readJsonBody(request);
    if (!parsed.ok) return parsed.response;
    body = parsed.body;
  }
  const options = { params: { site }, query: { path }, body };
  const opened =
    request.method === "POST"
      ? await requestContract(
          "post",
          "/api/v1/admin/task-knowledge/playbooks/{site}/restore",
          options,
        )
      : await requestContract(
          request.method === "PATCH" ? "patch" : "get",
          "/api/v1/admin/task-knowledge/playbooks/{site}",
          options,
        );
  if (!opened.ok)
    return errorResponse(opened.code, opened.message, opened.status);
  if (
    !opened.response.headers.get("Content-Type")?.includes("application/json")
  ) {
    return errorResponse(
      "INTERNAL_ERROR",
      "파일 요청의 응답을 읽지 못했어요.",
      502,
    );
  }
  return new Response(opened.response.body, {
    status: opened.response.status,
    headers: {
      "Content-Type": "application/json",
      "Cache-Control": "no-store",
    },
  });
}

export const GET = forward;
export const PATCH = forward;
export const POST = forward;
