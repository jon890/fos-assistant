import { NextResponse } from "next/server";
import { errorResponse } from "@/lib/api-response";
import { callContract } from "@/lib/control-plane";
import { readJsonBody } from "@/lib/json-body";

/** 온보딩 단계 하나를 끝내거나 건너뛴다. 값 저장은 화면이 먼저 한다. */
export async function POST(
  request: Request,
  { params }: { params: Promise<{ step: string }> },
) {
  const parsed = await readJsonBody(request);
  if (!parsed.ok) return parsed.response;
  const { step } = await params;
  const result = await callContract(
    "post",
    "/api/v1/me/onboarding/steps/{step}",
    { params: { step }, body: parsed.body },
  );
  if (!result.ok) {
    return errorResponse(result.code, result.message, result.status);
  }
  return NextResponse.json(result.data);
}
