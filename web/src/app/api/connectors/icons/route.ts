import { NextResponse } from "next/server";
import { callControlPlane } from "@/lib/control-plane";
import { errorResponse } from "@/lib/api-response";
import { safeConnectorIcons } from "@/lib/connector-icons";

/** 결과 메시지의 출처 아이콘을 그릴 플러그인 이름과 아이콘이다. 카탈로그 캐시만 읽는 가벼운 조회다 */
export async function GET() {
  const result = await callControlPlane<unknown>("/api/v1/connectors/icons");
  return result.ok
    ? NextResponse.json(safeConnectorIcons(result.data))
    : errorResponse(result.code, result.message, result.status);
}
