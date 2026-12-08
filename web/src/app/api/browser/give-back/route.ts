import { NextResponse } from "next/server";
import { callContract } from "@/lib/control-plane";
import { readJsonBody } from "@/lib/json-body";
import { errorResponse } from "@/lib/api-response";
import { rejectCrossOrigin } from "@/lib/same-origin";

/**
 * 「돌려주기」 다. 본문은 `{ handoffId? }` 이고 멈춘 일은 서버가 이어 간다. 성공하면 본문 없이 204 다.
 * 배포 전에 열어 둔 옛 웹은 본문 없이 보내므로 빈 본문은 `{}` 로 본다.
 */
export async function POST(request: Request) {
  const rejected = rejectCrossOrigin(request);
  if (rejected) return rejected;
  const empty = (await request.clone().text()).trim() === "";
  const parsed = empty
    ? ({ ok: true, body: {} } as const)
    : await readJsonBody(request);
  if (!parsed.ok) return parsed.response;
  const result = await callContract("post", "/api/v1/browser/give-back", {
    body: parsed.body,
  });
  if (!result.ok)
    return errorResponse(result.code, result.message, result.status);
  return new NextResponse(null, { status: 204 });
}
