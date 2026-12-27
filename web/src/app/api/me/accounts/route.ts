import { NextResponse } from "next/server";
import { errorResponse } from "@/lib/api-response";
import { callContract } from "@/lib/control-plane";
import { rejectCrossOrigin } from "@/lib/same-origin";
import { forwardAccount } from "@/lib/saved-accounts-route";

const PATH = "/api/v1/me/accounts";

/** 요청자 자신의 저장한 계좌다. 번호는 뒤 네 자리만 있다. 예금주가 있어 다른 출처의 요청은 거절한다. */
export async function GET(request: Request) {
  const rejected = rejectCrossOrigin(request);
  if (rejected) return rejected;
  const result = await callContract("get", PATH);
  return result.ok
    ? NextResponse.json(result.data)
    : errorResponse(result.code, result.message, result.status);
}

/** 계좌를 더한다. */
export async function POST(request: Request) {
  return rejectCrossOrigin(request) ?? forwardAccount(request, "POST", PATH);
}

/** 모두 지운다. 서버가 저장한 값을 읽지 못해도 지운다. */
export async function DELETE(request: Request) {
  const rejected = rejectCrossOrigin(request);
  if (rejected) return rejected;
  const result = await callContract("delete", PATH);
  return result.ok
    ? new NextResponse(null, { status: 204 })
    : errorResponse(result.code, result.message, result.status);
}
