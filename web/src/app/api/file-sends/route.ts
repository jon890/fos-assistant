import { NextResponse } from "next/server";
import { errorResponse } from "@/lib/api-response";
import { callContract } from "@/lib/control-plane";
import { fileSendErrorMessage } from "@/lib/file-send";
import { readJsonBody } from "@/lib/json-body";

/** 확인한 파일을 한 번 보낸다. 요청에서 표만 꺼내므로 받는 사람과 파일을 바꿔 보낼 수 없다. */
export async function POST(request: Request) {
  const parsed = await readJsonBody(request);
  if (!parsed.ok) return parsed.response;
  const { ticket } = parsed.body;
  if (typeof ticket !== "string" || ticket.length === 0 || ticket.length > 64)
    return errorResponse(
      "VALIDATION_FAILED",
      "보낼 파일을 다시 확인해 주세요.",
      400,
    );
  const result = await callContract("post", "/api/v1/file-sends", {
    body: { ticket },
  });
  if (!result.ok)
    return errorResponse(
      result.code,
      fileSendErrorMessage(result.code),
      result.status,
    );
  return NextResponse.json(result.data);
}
