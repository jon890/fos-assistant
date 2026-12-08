import { NextResponse } from "next/server";
import { errorResponse } from "@/lib/api-response";
import { callContract } from "@/lib/control-plane";

/** 접속 한 번을 알린다. 서버가 온보딩 창을 띄울지 정하고 띄운 횟수를 센다. */
export async function POST() {
  const result = await callContract("post", "/api/v1/me/onboarding/visit");
  if (!result.ok) {
    return errorResponse(result.code, result.message, result.status);
  }
  return NextResponse.json(result.data);
}
