import { NextResponse } from "next/server";
import { errorResponse } from "@/lib/api-response";
import { callContract } from "@/lib/control-plane";

/** 띄운 횟수를 올리지 않고 지금 온보딩 진행을 읽는다. 「프로필 채우기 이어 하기」 띠가 쓴다. */
export async function GET() {
  const result = await callContract("get", "/api/v1/me/onboarding");
  if (!result.ok) {
    return errorResponse(result.code, result.message, result.status);
  }
  return NextResponse.json(result.data);
}
