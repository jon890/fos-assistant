import { NextResponse } from "next/server";
import { callControlPlane } from "@/lib/control-plane";
import { readJsonBody } from "@/lib/json-body";
import { errorResponse } from "@/lib/api-response";

/** 그 사용자의 받아들이기 전 제안과 열린 할 일이다. */
export async function GET() {
  const result = await callControlPlane("/api/v1/follow-ups");
  return result.ok
    ? NextResponse.json(result.data)
    : errorResponse(result.code, result.message, result.status);
}

/** 사람이 할 일을 직접 더한다. 바로 열린 할 일이 된다. */
export async function POST(request: Request) {
  const parsed = await readJsonBody(request);
  if (!parsed.ok) return parsed.response;
  const result = await callControlPlane("/api/v1/follow-ups", {
    method: "POST",
    body: parsed.body,
  });
  return result.ok
    ? NextResponse.json(result.data)
    : errorResponse(result.code, result.message, result.status);
}
