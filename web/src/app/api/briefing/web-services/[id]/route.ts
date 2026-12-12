import { NextResponse } from "next/server";
import { errorResponse } from "@/lib/api-response";
import { callContract } from "@/lib/control-plane";
import { readJsonBody } from "@/lib/json-body";

type Context = { params: Promise<{ id: string }> };

/** 요청자의 그 웹 서비스의 켜짐이나 읽을 것을 바꾼다. */
export async function PATCH(request: Request, { params }: Context) {
  const parsed = await readJsonBody(request);
  if (!parsed.ok) return parsed.response;
  const { id } = await params;
  const result = await callContract(
    "patch",
    "/api/v1/briefing/web-services/{id}",
    { params: { id }, body: parsed.body },
  );
  if (!result.ok) {
    return errorResponse(result.code, result.message, result.status);
  }
  return NextResponse.json(result.data);
}

/** 요청자의 그 웹 서비스와 읽을 것을 지운다. */
export async function DELETE(_request: Request, { params }: Context) {
  const { id } = await params;
  const result = await callContract(
    "delete",
    "/api/v1/briefing/web-services/{id}",
    { params: { id } },
  );
  if (!result.ok) {
    return errorResponse(result.code, result.message, result.status);
  }
  return NextResponse.json(result.data);
}
