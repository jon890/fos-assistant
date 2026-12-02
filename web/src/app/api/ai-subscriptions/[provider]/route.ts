import { NextResponse } from "next/server";
import { errorResponse } from "@/lib/api-response";
import { callControlPlane } from "@/lib/control-plane";
import { readJsonBody } from "@/lib/json-body";

function path(provider: string): string {
  return `/api/v1/ai-subscriptions/${encodeURIComponent(provider)}`;
}

/** 요청자의 그 구독 토큰을 넣거나 바꾼다. 본문은 `{value}` 이고 응답에 원문은 없다. */
export async function PUT(
  request: Request,
  { params }: { params: Promise<{ provider: string }> },
) {
  const parsed = await readJsonBody(request);
  if (!parsed.ok) return parsed.response;
  const { provider } = await params;
  const result = await callControlPlane(path(provider), {
    method: "PUT",
    body: parsed.body,
  });
  if (!result.ok) {
    return errorResponse(result.code, result.message, result.status);
  }
  return NextResponse.json(result.data);
}

/** 요청자의 그 구독 토큰을 지운다. 없어도 204 다. */
export async function DELETE(
  _request: Request,
  { params }: { params: Promise<{ provider: string }> },
) {
  const { provider } = await params;
  const result = await callControlPlane(path(provider), { method: "DELETE" });
  if (!result.ok) {
    return errorResponse(result.code, result.message, result.status);
  }
  return new NextResponse(null, { status: 204 });
}
