import { NextResponse } from "next/server";
import { callContract } from "@/lib/control-plane";
import { errorResponse } from "@/lib/api-response";

/** 관리자. 「지금 돌리기」 가 고를 평가 묶음 목록이다. 권한은 Control Plane 이 확인한다. */
export async function GET() {
  const result = await callContract(
    "get",
    "/api/v1/admin/quality/eval-bundles",
  );
  return result.ok
    ? NextResponse.json(result.data)
    : errorResponse(result.code, result.message, result.status);
}
