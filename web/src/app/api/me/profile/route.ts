import { NextResponse } from "next/server";
import { errorResponse } from "@/lib/api-response";
import { callContract } from "@/lib/control-plane";
import { readJsonBody } from "@/lib/json-body";

/** 요청자 자신의 사용자 프로필을 읽는다(docs/features/memory/user-profile/design.md 의 「화면 API(PR1, 기억 목록 칸은 PR2)」). */
export async function GET() {
  const result = await callContract("get", "/api/v1/me/profile");
  if (!result.ok) {
    return errorResponse(result.code, result.message, result.status);
  }
  return NextResponse.json(result.data);
}

/** 본문에 있는 칸만 바꾼다. 검사 실패의 `reason` 은 화면이 까닭을 보이도록 그대로 넘긴다. */
export async function PATCH(request: Request) {
  const parsed = await readJsonBody(request);
  if (!parsed.ok) return parsed.response;
  const result = await callContract("patch", "/api/v1/me/profile", {
    body: parsed.body,
  });
  if (!result.ok) {
    const { code, message, status, reason } = result;
    return errorResponse(code, message, status, { reason });
  }
  return NextResponse.json(result.data);
}
