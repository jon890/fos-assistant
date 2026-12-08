import { NextResponse } from "next/server";
import { errorResponse } from "@/lib/api-response";
import { callContract } from "@/lib/control-plane";
import { readJsonBody } from "@/lib/json-body";

/** 하다 만 일 카드를 탭에서 숨긴다. 성공하면 본문 없이 204 다(task-catalog design 「숨기기와 시작 기록(PR3)」) */
export async function POST(request: Request) {
  const parsed = await readJsonBody(request);
  if (!parsed.ok) return parsed.response;
  const { id, requestKey } = parsed.body;
  const result = await callContract(
    "post",
    "/api/v1/task-catalog/resume/hide",
    { body: { id, requestKey } },
  );
  return result.ok
    ? new NextResponse(null, { status: 204 })
    : errorResponse(result.code, result.message, result.status);
}
