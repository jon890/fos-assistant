import { NextResponse } from "next/server";
import { callContract } from "@/lib/control-plane";
import { readJsonBody } from "@/lib/json-body";
import { errorResponse } from "@/lib/api-response";

/** 내 푸시 설정이다. 정하지 않은 사용자에게도 서버가 처음 값을 준다. */
export async function GET() {
  const result = await callContract("get", "/api/v1/push/settings");
  if (!result.ok) {
    return errorResponse(result.code, result.message, result.status);
  }
  return NextResponse.json(result.data);
}

/** 조용한 시간의 켜짐과 시작, 끝(`HH:mm`)을 바꾼다. 사용자는 세션이 정한다. */
export async function PUT(request: Request) {
  const parsed = await readJsonBody(request);
  if (!parsed.ok) return parsed.response;
  const result = await callContract("put", "/api/v1/push/settings", {
    body: parsed.body,
  });
  if (!result.ok) {
    return errorResponse(result.code, result.message, result.status);
  }
  return NextResponse.json(result.data);
}
