import { NextResponse } from "next/server";
import { errorResponse } from "@/lib/api-response";
import { callContract } from "@/lib/control-plane";
import { rejectCrossOrigin } from "@/lib/same-origin";

/** 관리자. 서버가 메모리에 둔 설정과 글을 모두 다시 읽게 한다. 권한은 Control Plane 이 확인한다. */
export async function POST(request: Request) {
  const rejected = rejectCrossOrigin(request);
  if (rejected) return rejected;
  const result = await callContract("post", "/api/v1/admin/caches/refresh");
  return result.ok
    ? NextResponse.json(result.data)
    : errorResponse(result.code, result.message, result.status);
}
