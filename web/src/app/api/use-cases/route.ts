import { NextResponse } from "next/server";
import { callControlPlane } from "@/lib/control-plane";
import { errorResponse } from "@/lib/api-response";
import { safeUseCases } from "@/lib/use-cases";

/**
 * 요청자의 사용 사례 두 묶음이다(single-chat-ui design 「사용 사례」). Control Plane 이 아직 이 API 를 갖지 않으면(404)
 * 두 묶음을 비워 보낸다. 묶음 판정은 Control Plane 이 하고, 이 라우트는 모양만 맞춘다.
 */
export async function GET() {
  const result = await callControlPlane<unknown>("/api/v1/use-cases");
  if (!result.ok) {
    if (result.status === 404)
      return NextResponse.json({ available: [], connectable: [] });
    return errorResponse(result.code, result.message, result.status);
  }
  return NextResponse.json(safeUseCases(result.data));
}
