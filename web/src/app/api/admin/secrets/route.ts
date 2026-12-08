import { NextResponse } from "next/server";
import { callContract } from "@/lib/control-plane";
import { errorResponse } from "@/lib/api-response";

/** 관리자. 서버 비밀값의 상태다. 원문은 없다. 권한은 Control Plane 이 확인한다. */
export async function GET() {
  const result = await callContract("get", "/api/v1/admin/secrets");
  return result.ok
    ? NextResponse.json(result.data)
    : errorResponse(result.code, result.message, result.status);
}
