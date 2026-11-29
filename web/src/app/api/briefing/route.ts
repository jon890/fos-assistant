import { NextResponse } from "next/server";
import { errorResponse } from "@/lib/api-response";
import { callControlPlane } from "@/lib/control-plane";
import { readJsonBody } from "@/lib/json-body";

/** 요청자의 아침 브리핑 설정을 Control Plane 에서 읽는다. */
export async function GET() {
  const result = await callControlPlane("/api/v1/briefing");
  if (!result.ok) {
    return errorResponse(result.code, result.message, result.status);
  }
  return NextResponse.json(result.data);
}

/** 켜짐과 시각(`HH:mm`)을 바꾼다. */
export async function PUT(request: Request) {
  const parsed = await readJsonBody(request);
  if (!parsed.ok) return parsed.response;

  const result = await callControlPlane("/api/v1/briefing", {
    method: "PUT",
    body: parsed.body,
  });
  if (!result.ok) {
    return errorResponse(result.code, result.message, result.status);
  }
  return NextResponse.json(result.data);
}
