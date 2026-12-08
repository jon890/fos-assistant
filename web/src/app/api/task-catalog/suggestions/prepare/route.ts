import { NextResponse } from "next/server";
import { errorResponse } from "@/lib/api-response";
import { callContract } from "@/lib/control-plane";

/** 탭을 열 때 한 번 보내는 준비 요청이다. 그날 제안이 없으면 서버가 배경에서 실행을 연다 */
export async function POST() {
  const result = await callContract(
    "post",
    "/api/v1/task-catalog/suggestions/prepare",
  );
  return result.ok
    ? NextResponse.json(result.data)
    : errorResponse(result.code, result.message, result.status);
}
