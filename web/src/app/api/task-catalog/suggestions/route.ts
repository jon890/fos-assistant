import { NextResponse } from "next/server";
import { errorResponse } from "@/lib/api-response";
import { callContract } from "@/lib/control-plane";

/** 그날 비서 제안의 상태와 카드다. 실행을 열지 않는다(task-catalog design 「제안의 하루와 상태(PR3)」) */
export async function GET() {
  const result = await callContract("get", "/api/v1/task-catalog/suggestions");
  return result.ok
    ? NextResponse.json(result.data)
    : errorResponse(result.code, result.message, result.status);
}
