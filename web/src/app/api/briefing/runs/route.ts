import { NextResponse } from "next/server";
import { errorResponse } from "@/lib/api-response";
import { callContract } from "@/lib/control-plane";

/** 아침 브리핑을 예정 시각을 기다리지 않고 한 번 돌린다. 시작했는지만 답하고 끝나기를 기다리지 않는다. */
export async function POST() {
  const result = await callContract("post", "/api/v1/briefing/runs");
  if (!result.ok) {
    return errorResponse(result.code, result.message, result.status);
  }
  return NextResponse.json(result.data, { status: result.status });
}
