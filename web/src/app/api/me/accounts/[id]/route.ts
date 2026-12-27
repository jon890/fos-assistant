import { NextResponse } from "next/server";
import { errorResponse } from "@/lib/api-response";
import { callContract } from "@/lib/control-plane";
import { rejectCrossOrigin } from "@/lib/same-origin";
import { isAccountId } from "@/lib/saved-accounts";
import { accountNotFound, forwardAccount } from "@/lib/saved-accounts-route";

type Context = { params: Promise<{ id: string }> };

/** 온 칸만 고친다. 번호도 받는다. */
export async function PATCH(request: Request, { params }: Context) {
  const rejected = rejectCrossOrigin(request);
  if (rejected) return rejected;
  const { id } = await params;
  if (!isAccountId(id)) return accountNotFound();
  return forwardAccount(request, "PATCH", `/api/v1/me/accounts/${id}`);
}

/** 계좌 하나를 지운다. */
export async function DELETE(request: Request, { params }: Context) {
  const rejected = rejectCrossOrigin(request);
  if (rejected) return rejected;
  const { id } = await params;
  if (!isAccountId(id)) return accountNotFound();
  const result = await callContract("delete", "/api/v1/me/accounts/{id}", {
    params: { id },
  });
  return result.ok
    ? new NextResponse(null, { status: 204 })
    : errorResponse(result.code, result.message, result.status);
}
