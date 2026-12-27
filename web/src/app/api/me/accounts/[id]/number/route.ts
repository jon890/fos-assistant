import { NextResponse } from "next/server";
import { errorResponse } from "@/lib/api-response";
import { callContract } from "@/lib/control-plane";
import { rejectCrossOrigin } from "@/lib/same-origin";
import { isAccountId } from "@/lib/saved-accounts";
import { accountNotFound } from "@/lib/saved-accounts-route";

/** 번호 전체를 본인에게 준다. 미리 읽기와 캐시, 주소 기록에 남지 않도록 POST 이고 저장하지 말라고 알린다. */
export async function POST(
  request: Request,
  { params }: { params: Promise<{ id: string }> },
) {
  const rejected = rejectCrossOrigin(request);
  if (rejected) return rejected;
  const { id } = await params;
  if (!isAccountId(id)) return accountNotFound();
  const result = await callContract("post", "/api/v1/me/accounts/{id}/number", {
    params: { id },
  });
  return result.ok
    ? NextResponse.json(result.data, {
        headers: { "Cache-Control": "no-store" },
      })
    : errorResponse(result.code, result.message, result.status);
}
