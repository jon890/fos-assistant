import { NextResponse } from "next/server";
import { callControlPlane } from "@/lib/control-plane";
import { errorResponse } from "@/lib/api-response";

/** 「할 일」 보드의 대기와 진행 중 작업이다. 사용자는 Control Plane 이 웹 토큰으로 정한다(docs/features/agent/work-tree/design.md 의 「보드 화면(PR2)」). */
export async function GET() {
  const result = await callControlPlane("/api/v1/work-tree");
  return result.ok
    ? NextResponse.json(result.data)
    : errorResponse(result.code, result.message, result.status);
}
