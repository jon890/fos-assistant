import { NextResponse } from "next/server";
import { errorResponse } from "@/lib/api-response";
import { callControlPlane } from "@/lib/control-plane";

/** 요청자의 「AI 구독」 줄을 Control Plane 에서 읽는다. 관리자가 켠 범주와 토큰이 남은 범주만 온다. */
export async function GET() {
  const result = await callControlPlane("/api/v1/ai-subscriptions");
  if (!result.ok) {
    return errorResponse(result.code, result.message, result.status);
  }
  return NextResponse.json(result.data);
}
