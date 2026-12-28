import { NextResponse } from "next/server";
import { errorResponse } from "@/lib/api-response";
import { callContract } from "@/lib/control-plane";

export async function GET() {
  const result = await callContract("get", "/api/v1/admin/instructions");
  return result.ok
    ? NextResponse.json(result.data, { status: result.status })
    : errorResponse(result.code, result.message, result.status);
}
