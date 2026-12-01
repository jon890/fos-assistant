import { NextResponse } from "next/server";
import { callControlPlane } from "@/lib/control-plane";
import { readJsonBody } from "@/lib/json-body";
import { errorResponse } from "@/lib/api-response";
import { rejectCrossOrigin } from "@/lib/same-origin";

type Context = { params: Promise<{ site: string }> };

function respond(result: Awaited<ReturnType<typeof callControlPlane>>) {
  return result.ok
    ? NextResponse.json(result.data)
    : errorResponse(result.code, result.message, result.status);
}

/** Control Plane 경로다. 사이트는 주소 한 조각으로만 넘긴다. */
async function path(context: Context): Promise<string> {
  const { site } = await context.params;
  return `/api/v1/browser/saved-logins/${encodeURIComponent(site)}`;
}

/** 그 사이트의 「저장과 자동 다시 로그인」 스위치를 바꾼다. 본문은 `{ enabled }` 이고 바뀐 목록이 온다. */
export async function PATCH(request: Request, context: Context) {
  const rejected = rejectCrossOrigin(request);
  if (rejected) return rejected;
  const parsed = await readJsonBody(request);
  if (!parsed.ok) return parsed.response;
  return respond(
    await callControlPlane(await path(context), {
      method: "PATCH",
      body: parsed.body,
    }),
  );
}

/** 그 사이트의 아이디와 비밀번호를 지운다. 스위치와 기록은 남고 바뀐 목록이 온다. */
export async function DELETE(request: Request, context: Context) {
  const rejected = rejectCrossOrigin(request);
  if (rejected) return rejected;
  return respond(
    await callControlPlane(await path(context), { method: "DELETE" }),
  );
}
