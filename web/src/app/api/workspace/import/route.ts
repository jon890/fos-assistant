import { NextResponse } from "next/server";
import { callContract } from "@/lib/control-plane";
import { errorResponse } from "@/lib/api-response";
import { readJsonBody } from "@/lib/json-body";

/** 작업 폴더의 파일 하나를 「내 파일」 로 가져온다. 경로만 옮긴다. 주인과 공간은 Control Plane 이 인증 사용자로 정한다. */
export async function POST(request: Request) {
  const parsed = await readJsonBody(request);
  if (!parsed.ok) return parsed.response;
  const { path } = parsed.body;
  if (typeof path !== "string" || path === "")
    return errorResponse(
      "VALIDATION_FAILED",
      "가져올 파일을 확인해 주세요.",
      400,
    );
  const result = await callContract("post", "/api/v1/workspace/import", {
    body: { path },
  });
  if (!result.ok)
    return errorResponse(result.code, result.message, result.status);
  return NextResponse.json(result.data);
}
