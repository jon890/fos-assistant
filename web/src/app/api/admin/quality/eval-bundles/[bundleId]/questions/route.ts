import { NextResponse } from "next/server";
import { callContract } from "@/lib/control-plane";
import { errorResponse } from "@/lib/api-response";

/** 관리자. 묶음 하나의 문항과 마지막 결과다. 권한과 묶음은 Control Plane 이 확인한다. */
export async function GET(
  _request: Request,
  context: { params: Promise<{ bundleId: string }> },
) {
  const { bundleId } = await context.params;
  const result = await callContract(
    "get",
    "/api/v1/admin/quality/eval-bundles/{bundleId}/questions",
    { params: { bundleId } },
  );
  return result.ok
    ? NextResponse.json(result.data)
    : errorResponse(result.code, result.message, result.status);
}
