import { NextResponse } from "next/server";
import { errorResponse } from "@/lib/api-response";
import { callContract } from "@/lib/control-plane";
import { forwardSecretBody } from "@/lib/forward-secret-body";
import { IDENTITY_BODY_LIMIT } from "@/lib/my-identity";
import { rejectCrossOrigin } from "@/lib/same-origin";

const PATH = "/api/v1/me/identity";

/** 요청자 자신의 본인 정보 가운데 보이는 칸이다. 이름이 있어 다른 출처의 요청은 거절한다. */
export async function GET(request: Request) {
  const rejected = rejectCrossOrigin(request);
  if (rejected) return rejected;
  const result = await callContract("get", PATH);
  return result.ok
    ? NextResponse.json(result.data)
    : errorResponse(result.code, result.message, result.status);
}

/** 온 칸만 바꾼다. */
export async function PATCH(request: Request) {
  return (
    rejectCrossOrigin(request) ??
    forwardSecretBody(request, {
      method: "PATCH",
      path: PATH,
      limit: IDENTITY_BODY_LIMIT,
      message: () => "본인 정보를 저장하지 못했습니다",
    })
  );
}

/** 저장한 값을 모두 지운다. 스위치는 남는다. */
export async function DELETE(request: Request) {
  const rejected = rejectCrossOrigin(request);
  if (rejected) return rejected;
  const result = await callContract("delete", PATH);
  return result.ok
    ? NextResponse.json(result.data)
    : errorResponse(result.code, result.message, result.status);
}
