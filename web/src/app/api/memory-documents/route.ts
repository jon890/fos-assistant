import { NextResponse } from "next/server";
import { errorResponse } from "@/lib/api-response";
import { callContract } from "@/lib/control-plane";
import type { ControlPlaneResult } from "@/lib/control-plane-result";
import type {
  MemoryDocument,
  MemoryDocumentDetail,
} from "@/lib/memory-document";
import { readJsonBody } from "@/lib/json-body";

function response(
  result: ControlPlaneResult<MemoryDocumentDetail | readonly MemoryDocument[]>,
) {
  if (!result.ok)
    return errorResponse(result.code, result.message, result.status);
  return NextResponse.json(result.data, {
    headers: { "Cache-Control": "no-store" },
  });
}

/** 목록은 본문을 싣지 않는다. 본문은 문서 하나를 열 때만 받는다. */
export async function GET() {
  return response(await callContract("get", "/api/v1/memory-documents"));
}

export async function POST(request: Request) {
  const parsed = await readJsonBody(request);
  if (!parsed.ok) return parsed.response;
  return response(
    await callContract("post", "/api/v1/memory-documents", {
      body: parsed.body,
    }),
  );
}
