import { errorResponse } from "@/lib/api-response";
import { requestContract } from "@/lib/control-plane";
import { readJsonBody } from "@/lib/json-body";
import { rejectCrossOrigin } from "@/lib/same-origin";
import { INSTRUCTION_KEY } from "@fos/admin/lib/instructions-api.ts";

export type InstructionRouteContext = { params: Promise<{ key: string }> };

const BASE = "/api/v1/admin/instructions/{key}";

export async function instructionRoute(
  request: Request,
  context: InstructionRouteContext,
  action: "read" | "save" | "restore",
): Promise<Response> {
  const { key } = await context.params;
  if (!INSTRUCTION_KEY.test(key))
    return errorResponse(
      "VALIDATION_FAILED",
      "지시문 이름이 올바르지 않아요.",
      400,
    );

  const params = { key };
  if (action === "read")
    return instructionResponse(await requestContract("get", BASE, { params }));

  const rejected = rejectCrossOrigin(request);
  if (rejected) return rejected;
  const parsed = await readJsonBody(request);
  if (!parsed.ok) return parsed.response;

  const options = { params, body: parsed.body };
  const opened =
    action === "restore"
      ? await requestContract("post", `${BASE}/restore`, options)
      : await requestContract("put", BASE, options);
  return instructionResponse(opened);
}

/** 이 경로의 오류에는 화면이 확인할 보호 문장 목록도 들어 있다. */
function instructionResponse(
  opened: Awaited<ReturnType<typeof requestContract>>,
): Response {
  if (!opened.ok)
    return errorResponse(opened.code, opened.message, opened.status);
  const { response } = opened;
  if (!response.headers.get("Content-Type")?.includes("application/json"))
    return errorResponse("INTERNAL_ERROR", "지시문 응답을 읽지 못했어요.", 502);

  return new Response(response.body, {
    status: response.status,
    headers: {
      "Content-Type": "application/json",
      "Cache-Control": "no-store",
    },
  });
}
