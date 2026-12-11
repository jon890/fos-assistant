import { NextResponse } from "next/server";
import { callContract } from "@/lib/control-plane";
import type { ControlPlaneResult } from "@/lib/control-plane-result";
import type { SavedLoginList } from "@/lib/saved-logins";
import { readJsonBody } from "@/lib/json-body";
import { errorResponse } from "@/lib/api-response";
import { rejectCrossOrigin } from "@/lib/same-origin";

type Context = { params: Promise<{ site: string }> };

/** 줄의 종류 질의다. 아는 값만 넘기고 없으면 서버가 로그인 줄로 읽는다. */
function kindQuery(request: Request): { kind?: "LOGIN" | "SIMPLE_AUTH" } {
  const kind = new URL(request.url).searchParams.get("kind");
  return kind === "LOGIN" || kind === "SIMPLE_AUTH" ? { kind } : {};
}

function respond(result: ControlPlaneResult<SavedLoginList>) {
  return result.ok
    ? NextResponse.json(result.data)
    : errorResponse(result.code, result.message, result.status);
}

/** 그 줄의 「저장과 자동 다시 로그인」 스위치를 바꾼다. 질의 `kind` 로 간편인증 줄을 고른다. 본문은 `{ enabled }` 이고 바뀐 목록이 온다. */
export async function PATCH(request: Request, context: Context) {
  const rejected = rejectCrossOrigin(request);
  if (rejected) return rejected;
  const parsed = await readJsonBody(request);
  if (!parsed.ok) return parsed.response;
  return respond(
    await callContract("patch", "/api/v1/browser/saved-logins/{site}", {
      params: await context.params,
      query: kindQuery(request),
      body: parsed.body,
    }),
  );
}

/** 그 줄의 저장한 값과 그 사이트의 쿠키를 지운다. 질의 `kind` 로 간편인증 줄을 고른다. 바뀐 목록이 온다. */
export async function DELETE(request: Request, context: Context) {
  const rejected = rejectCrossOrigin(request);
  if (rejected) return rejected;
  return respond(
    await callContract("delete", "/api/v1/browser/saved-logins/{site}", {
      params: await context.params,
      query: kindQuery(request),
    }),
  );
}
