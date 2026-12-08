import { NextResponse } from "next/server";
import { callContract } from "@/lib/control-plane";
import { readJsonBody } from "@/lib/json-body";
import { errorResponse } from "@/lib/api-response";

function response(result: Awaited<ReturnType<typeof callContract>>) {
  if (!result.ok) {
    return errorResponse(result.code, result.message, result.status);
  }
  return NextResponse.json(result.data);
}

export async function GET() {
  return response(await callContract("get", "/api/v1/admin/people"));
}

export async function POST(request: Request) {
  const parsed = await readJsonBody(request);
  if (!parsed.ok) return parsed.response;
  const body = parsed.body;
  return response(await callContract("post", "/api/v1/admin/people", { body }));
}
