import { NextResponse } from "next/server";
import { errorResponse } from "@/lib/api-response";
import { callContract } from "@/lib/control-plane";

/** 확인 전 칸을 그 값으로 확인한다. */
export async function POST(
  _request: Request,
  { params }: { params: Promise<{ field: string }> },
) {
  const { field } = await params;
  const result = await callContract(
    "post",
    "/api/v1/me/profile/{field}/confirm",
    { params: { field } },
  );
  if (!result.ok) {
    return errorResponse(result.code, result.message, result.status);
  }
  return NextResponse.json(result.data);
}
