import { NextResponse } from "next/server";
import { errorResponse } from "@/lib/api-response";
import { callContract } from "@/lib/control-plane";
import { readJsonBody } from "@/lib/json-body";

/** 출처별 지우기로 지운 줄을 되돌린다. 대화에서 지운 줄은 서버가 되돌리지 않는다. */
export async function POST(request: Request) {
  const parsed = await readJsonBody(request);
  if (!parsed.ok) return parsed.response;
  const result = await callContract(
    "post",
    "/api/v1/memories/forget-by-provenance/undo",
    { body: parsed.body },
  );
  return result.ok
    ? NextResponse.json(result.data, {
        headers: { "Cache-Control": "no-store" },
      })
    : errorResponse(result.code, result.message, result.status);
}
