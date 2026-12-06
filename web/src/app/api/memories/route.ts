import { NextResponse } from "next/server";
import { callContract } from "@/lib/control-plane";
import type { ControlPlaneResult } from "@/lib/control-plane-result";
import type { Memory } from "@/components/memory/memory-list";
import { readJsonBody } from "@/lib/json-body";
import { errorResponse } from "@/lib/api-response";

function response(result: ControlPlaneResult<Memory | readonly Memory[]>) {
  if (!result.ok)
    return errorResponse(result.code, result.message, result.status);
  return NextResponse.json(result.data);
}

export async function GET() {
  return response(await callContract("get", "/api/v1/memories"));
}

export async function POST(request: Request) {
  const parsed = await readJsonBody(request);
  if (!parsed.ok) return parsed.response;
  return response(
    await callContract("post", "/api/v1/memories", {
      body: parsed.body,
    }),
  );
}
