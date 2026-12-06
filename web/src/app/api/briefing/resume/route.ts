import { NextResponse } from "next/server";
import { errorResponse } from "@/lib/api-response";
import { callControlPlane } from "@/lib/control-plane";
import { readJsonBody } from "@/lib/json-body";

/** 아침 브리핑 답의 [이어 하기] 다. 요청자는 세션이 정하고 본문의 메시지와 항목만 넘긴다(resume-yesterday 설계 「이어 하기 API(PR2)」) */
export async function POST(request: Request) {
  const parsed = await readJsonBody(request);
  if (!parsed.ok) return parsed.response;
  const result = await callControlPlane("/api/v1/briefing/resume", {
    method: "POST",
    body: parsed.body,
  });
  if (!result.ok) {
    return errorResponse(result.code, result.message, result.status);
  }
  return NextResponse.json(result.data);
}
