import { NextResponse } from "next/server";
import { errorResponse } from "@/lib/api-response";
import { forwardControlPlane } from "@/lib/control-plane";
import { readControlPlaneResult } from "@/lib/control-plane-result";
import { readLimited } from "@/lib/handoff-login-route";
import { ACCOUNT_BODY_LIMIT } from "@/lib/saved-accounts";

/** 계좌번호가 든 본문을 상한까지 바이트로 읽어 해석하지 않고 그대로 넘기고 비운다. 본문 조각은 로그와 오류 응답에 넣지 않는다. */
export async function forwardAccount(
  request: Request,
  method: "POST" | "PATCH",
  path: string,
): Promise<Response> {
  const body = await readLimited(request, ACCOUNT_BODY_LIMIT).catch(() => null);
  if (body === null || body.byteLength === 0)
    return errorResponse(
      "VALIDATION_FAILED",
      "계좌 정보를 확인해 주세요.",
      400,
    );
  try {
    const forwarded = await forwardControlPlane(path, {
      method,
      contentType: "application/json",
      body: new ReadableStream<Uint8Array>({
        start(controller) {
          controller.enqueue(body);
          controller.close();
        },
      }),
    });
    if (!forwarded.ok)
      return errorResponse(forwarded.code, forwarded.message, forwarded.status);
    const { response } = forwarded;
    const result = readControlPlaneResult(
      response.status,
      await response.text(),
    );
    return result.ok
      ? NextResponse.json(result.data)
      : errorResponse(result.code, result.message, result.status);
  } catch {
    return errorResponse(
      "INTERNAL_ERROR",
      "계좌를 저장하지 못했어요. 잠시 뒤 다시 해 주세요.",
      502,
    );
  } finally {
    body.fill(0);
  }
}

/** id 의 모양이 틀렸을 때의 답이다. 없는 계좌와 같다. */
export function accountNotFound(): Response {
  return errorResponse(
    "SAVED_ACCOUNT_NOT_FOUND",
    "저장한 계좌를 찾지 못했어요. 화면을 다시 열어 주세요.",
    404,
  );
}
