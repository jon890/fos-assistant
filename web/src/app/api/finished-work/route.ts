import { NextResponse } from "next/server";
import { callControlPlane } from "@/lib/control-plane";
import { errorResponse } from "@/lib/api-response";

/** 「할 일」 화면의 최근 7일 완료한 일이다. 기간은 서버가 정한다(docs/features/chat/todo-screen/design.md 의 「완료한 일 응답(PR1)」). */
export async function GET() {
  const result = await callControlPlane("/api/v1/finished-work");
  return result.ok
    ? NextResponse.json(result.data)
    : errorResponse(result.code, result.message, result.status);
}
