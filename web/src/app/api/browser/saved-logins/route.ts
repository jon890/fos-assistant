import { NextResponse } from "next/server";
import { callControlPlane } from "@/lib/control-plane";
import { errorResponse } from "@/lib/api-response";

/** 「저장한 로그인」 목록이다. 기능이 꺼져 있어도 200 으로 `available: false` 를 받는다. 비밀번호 칸은 없다. */
export async function GET() {
  const result = await callControlPlane("/api/v1/browser/saved-logins");
  return result.ok
    ? NextResponse.json(result.data)
    : errorResponse(result.code, result.message, result.status);
}
