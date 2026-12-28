import { NextResponse } from "next/server";
import { errorResponse } from "@/lib/api-response";
import { CONNECTOR_ID_PATTERN } from "@/lib/connection";
import { callContract } from "@/lib/control-plane";
import { fileSendErrorMessage } from "@/lib/file-send";
import { readJsonBody } from "@/lib/json-body";

const REQUEST_ID = /^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$/;

/** 내 파일 하나를 연결한 본인에게 바로 보낸다. 요청에서 세 값만 꺼내므로 받는 사람을 정할 수 없다. 내 파일인지는 Control Plane 이 확인한다. */
export async function POST(request: Request) {
  const parsed = await readJsonBody(request);
  if (!parsed.ok) return parsed.response;
  const { connectorId, fileId, requestId } = parsed.body;
  if (
    typeof connectorId !== "string" ||
    !CONNECTOR_ID_PATTERN.test(connectorId) ||
    !Number.isSafeInteger(fileId) ||
    (fileId as number) <= 0 ||
    typeof requestId !== "string" ||
    !REQUEST_ID.test(requestId)
  )
    return errorResponse(
      "VALIDATION_FAILED",
      "보낼 파일을 확인해 주세요.",
      400,
    );
  const result = await callContract("post", "/api/v1/file-sends", {
    body: { connectorId, fileId: fileId as number, requestId },
  });
  if (!result.ok)
    return errorResponse(
      result.code,
      fileSendErrorMessage(result.code),
      result.status,
    );
  return NextResponse.json(result.data);
}
