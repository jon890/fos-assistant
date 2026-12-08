import { NextResponse } from "next/server";
import { errorResponse } from "@/lib/api-response";
import { callContract } from "@/lib/control-plane";
import { readJsonBody } from "@/lib/json-body";

/** 관리자가 그룹 도구 목록을 읽는다. */
export async function GET() {
  const result = await callContract("get", "/api/v1/admin/toolsets");
  return result.ok
    ? NextResponse.json(result.data)
    : errorResponse(result.code, result.message, result.status);
}

/** 관리자가 그룹에서 숨길 도구 목록을 저장한다. */
export async function PUT(request: Request) {
  const parsed = await readJsonBody(request);
  if (!parsed.ok) return parsed.response;
  const result = await callContract("put", "/api/v1/admin/toolsets", {
    body: parsed.body,
  });
  return result.ok
    ? new NextResponse(null, { status: result.status })
    : errorResponse(result.code, result.message, result.status);
}
