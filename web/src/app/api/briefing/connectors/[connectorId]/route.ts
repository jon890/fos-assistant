import { NextResponse } from "next/server";
import { errorResponse } from "@/lib/api-response";
import { callContract } from "@/lib/control-plane";
import { readJsonBody } from "@/lib/json-body";

export async function PUT(
  request: Request,
  { params }: { params: Promise<{ connectorId: string }> },
) {
  const parsed = await readJsonBody(request);
  if (!parsed.ok) return parsed.response;
  const { connectorId } = await params;
  const result = await callContract(
    "put",
    "/api/v1/briefing/connectors/{connectorId}",
    { params: { connectorId }, body: parsed.body },
  );
  if (!result.ok) {
    return errorResponse(result.code, result.message, result.status);
  }
  return NextResponse.json(result.data);
}
