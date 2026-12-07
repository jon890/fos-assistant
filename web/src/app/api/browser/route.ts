import { NextResponse } from "next/server";
import { callContract } from "@/lib/control-plane";
import type { BrowserView } from "@/lib/browser-api";
import type { ControlPlaneResult } from "@/lib/control-plane-result";
import { errorResponse } from "@/lib/api-response";
import { rejectCrossOrigin } from "@/lib/same-origin";

function respond(result: ControlPlaneResult<BrowserView | null>) {
  if (!result.ok)
    return errorResponse(result.code, result.message, result.status);
  return result.data === null
    ? new NextResponse(null, { status: result.status })
    : NextResponse.json(result.data);
}

/** 내 브라우저의 상태다. 기능이 꺼져 있어도 200 으로 `enabled: false` 를 받는다. */
export async function GET() {
  return respond(await callContract("get", "/api/v1/browser"));
}

/** 내 브라우저를 만든다. 꺼진 채로 생긴다. 본문이 없다. */
export async function POST(request: Request) {
  const rejected = rejectCrossOrigin(request);
  if (rejected) return rejected;
  return respond(await callContract("post", "/api/v1/browser"));
}

/** 내 브라우저를 끄고 프로필까지 지운다. */
export async function DELETE(request: Request) {
  const rejected = rejectCrossOrigin(request);
  if (rejected) return rejected;
  return respond(await callContract("delete", "/api/v1/browser"));
}
