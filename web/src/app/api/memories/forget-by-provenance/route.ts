import { NextResponse } from "next/server";
import { errorResponse } from "@/lib/api-response";
import { callContract } from "@/lib/control-plane";
import { readJsonBody } from "@/lib/json-body";

/** 그 출처 표시가 있는 요청자의 기억과 문서를 한꺼번에 지운다. 24시간 안에는 되돌린다. */
export async function POST(request: Request) {
  const parsed = await readJsonBody(request);
  if (!parsed.ok) return parsed.response;
  const result = await callContract(
    "post",
    "/api/v1/memories/forget-by-provenance",
    { body: parsed.body },
  );
  return result.ok
    ? NextResponse.json(result.data, {
        headers: { "Cache-Control": "no-store" },
      })
    : errorResponse(result.code, result.message, result.status);
}
