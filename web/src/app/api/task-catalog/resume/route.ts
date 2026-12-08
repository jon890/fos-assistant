import { NextResponse } from "next/server";
import { errorResponse } from "@/lib/api-response";
import { callContract } from "@/lib/control-plane";
import { readJsonBody } from "@/lib/json-body";

/** 맡길 일 탭 「이어서 하기」 절의 카드다. 요청자는 세션이 정한다(task-catalog design 「이어서 하기 원본(PR3)」) */
export async function GET() {
  const result = await callContract("get", "/api/v1/task-catalog/resume");
  return result.ok
    ? NextResponse.json(result.data)
    : errorResponse(result.code, result.message, result.status);
}

/** 「이어 하기」 다. 본문의 멈춤 열쇠만 넘기고 답은 브리핑 이어 하기와 같은 모양이다(task-catalog design 「이어 하기(PR3)」) */
export async function POST(request: Request) {
  const parsed = await readJsonBody(request);
  if (!parsed.ok) return parsed.response;
  const result = await callContract("post", "/api/v1/task-catalog/resume", {
    body: { id: parsed.body.id },
  });
  return result.ok
    ? NextResponse.json(result.data)
    : errorResponse(result.code, result.message, result.status);
}
