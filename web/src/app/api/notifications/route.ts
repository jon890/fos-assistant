import { NextResponse } from "next/server";
import { callContract } from "@/lib/control-plane";
import { errorResponse } from "@/lib/api-response";

/** 알림 목록 한 쪽이다. `cursor` 와 `limit` 만 Control Plane 에 넘긴다. */
export async function GET(request: Request) {
  const { searchParams } = new URL(request.url);
  const result = await callContract("get", "/api/v1/notifications", {
    query: {
      cursor: searchParams.get("cursor") ?? undefined,
      limit: searchParams.get("limit") ?? undefined,
    },
  });
  if (!result.ok) {
    return errorResponse(result.code, result.message, result.status);
  }
  return NextResponse.json(result.data);
}
