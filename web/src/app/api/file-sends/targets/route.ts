import { NextResponse } from "next/server";
import { errorResponse } from "@/lib/api-response";
import { callContract } from "@/lib/control-plane";
import { fileSendErrorMessage } from "@/lib/file-send";

/** 파일을 본인에게 보낼 수 있는 내 연결이다. 없으면 빈 목록이고 화면은 단추를 그리지 않는다. */
export async function GET() {
  const result = await callContract("get", "/api/v1/file-sends/targets");
  if (!result.ok)
    return errorResponse(
      result.code,
      fileSendErrorMessage(result.code),
      result.status,
    );
  return NextResponse.json(result.data);
}
