import { NextResponse } from "next/server";
import { errorResponse } from "@/lib/api-response";
import { callContract } from "@/lib/control-plane";

export async function GET(
  _request: Request,
  { params }: { params: Promise<{ publicId: string }> },
) {
  const { publicId } = await params;
  if (!/^[\da-f]{8}-(?:[\da-f]{4}-){3}[\da-f]{12}$/i.test(publicId)) {
    return errorResponse(
      "VALIDATION_FAILED",
      "작업 기록 번호가 올바르지 않아요.",
      400,
    );
  }

  const result = await callContract("get", "/api/v1/work-log/{publicId}/raw", {
    params: { publicId },
  });
  const response = result.ok
    ? NextResponse.json(result.data)
    : errorResponse(result.code, result.message, result.status);
  response.headers.set("Cache-Control", "no-store");
  return response;
}
