import { NextResponse } from "next/server";
import { callContract } from "@/lib/control-plane";
import { errorResponse } from "@/lib/api-response";

/** 관리자. 같은 품질 묶음의 평가끼리 응답 시간을 비교한다. 권한은 Control Plane 이 확인한다. */
export async function GET(
  _request: Request,
  context: { params: Promise<{ bundleId: string }> },
) {
  const { bundleId } = await context.params;
  const result = await callContract(
    "get",
    "/api/v1/admin/quality/eval-bundles/{bundleId}/response-times",
    { params: { bundleId } },
  );
  return result.ok
    ? NextResponse.json(result.data)
    : errorResponse(result.code, result.message, result.status);
}
