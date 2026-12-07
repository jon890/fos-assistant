import { NextResponse } from "next/server";
import { errorResponse } from "@/lib/api-response";
import { callControlPlane } from "@/lib/control-plane";

export async function GET() {
  const result = await callControlPlane(
    "/api/v1/admin/task-knowledge/playbooks",
  );
  return result.ok
    ? NextResponse.json(result.data, {
        headers: { "Cache-Control": "no-store" },
      })
    : errorResponse(result.code, result.message, result.status);
}
