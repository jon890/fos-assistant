import { NextResponse } from "next/server";
import { callContract } from "@/lib/control-plane";
import { errorResponse } from "@/lib/api-response";

/** 관리자. 문항 하나의 글과 90일 안의 결과다. 권한과 문항은 Control Plane 이 확인한다. */
export async function GET(
  _request: Request,
  context: { params: Promise<{ bundleId: string; questionId: string }> },
) {
  const { bundleId, questionId } = await context.params;
  const result = await callContract(
    "get",
    "/api/v1/admin/quality/eval-bundles/{bundleId}/questions/{questionId}",
    { params: { bundleId, questionId } },
  );
  return result.ok
    ? NextResponse.json(result.data)
    : errorResponse(result.code, result.message, result.status);
}
