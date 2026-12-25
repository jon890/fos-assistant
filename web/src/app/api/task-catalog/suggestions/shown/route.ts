import { NextResponse } from "next/server";
import { errorResponse } from "@/lib/api-response";
import { callContract } from "@/lib/control-plane";
import { readJsonBody } from "@/lib/json-body";

/** 화면에 보인 제안을 적는다. 본문의 번호 목록만 넘기고 꼴은 Control Plane 이 본다. 성공하면 본문 없이 204 다 */
export async function POST(request: Request) {
  const parsed = await readJsonBody(request);
  if (!parsed.ok) return parsed.response;
  const { ids } = parsed.body;
  if (!Array.isArray(ids) || !ids.every((id) => typeof id === "string"))
    return errorResponse(
      "VALIDATION_FAILED",
      "제안 번호가 올바르지 않아요.",
      400,
    );
  const result = await callContract(
    "post",
    "/api/v1/task-catalog/suggestions/shown",
    { body: { ids } },
  );
  return result.ok
    ? new NextResponse(null, { status: 204 })
    : errorResponse(result.code, result.message, result.status);
}
