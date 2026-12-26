import { NextResponse } from "next/server";
import { errorResponse } from "@/lib/api-response";
import { callContract, forwardControlPlane } from "@/lib/control-plane";
import { readLimited } from "@/lib/handoff-login-route";
import { IDENTITY_BODY_LIMIT } from "@/lib/my-identity";
import { rejectCrossOrigin } from "@/lib/same-origin";

const PATH = "/api/v1/me/identity";

/** 요청자 자신의 본인 정보 가운데 보이는 칸이다. 이름이 있어 다른 출처의 요청은 거절한다. */
export async function GET(request: Request) {
  const rejected = rejectCrossOrigin(request);
  if (rejected) return rejected;
  const result = await callContract("get", PATH);
  return result.ok
    ? NextResponse.json(result.data)
    : errorResponse(result.code, result.message, result.status);
}

/** 온 칸만 바꾼다. 본문을 상한까지 바이트로 읽어 해석하지 않고 그대로 넘기고 비운다. 본문 조각은 로그와 오류 응답에 넣지 않는다. */
export async function PATCH(request: Request) {
  const rejected = rejectCrossOrigin(request);
  if (rejected) return rejected;
  const body = await readLimited(request, IDENTITY_BODY_LIMIT).catch(
    () => null,
  );
  if (body === null || body.byteLength === 0) return failure(400);
  try {
    const forwarded = await forwardControlPlane(PATH, {
      method: "PATCH",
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
    if (response.ok) return NextResponse.json(await response.json());
    const answer: unknown = await response.json().catch(() => null);
    return failure(response.status, answer);
  } catch {
    return failure(502);
  } finally {
    body.fill(0);
  }
}

/** 저장한 값을 모두 지운다. 스위치는 남는다. */
export async function DELETE(request: Request) {
  const rejected = rejectCrossOrigin(request);
  if (rejected) return rejected;
  const result = await callContract("delete", PATH);
  return result.ok
    ? NextResponse.json(result.data)
    : errorResponse(result.code, result.message, result.status);
}

/** 서버가 준 코드만 옮기고 글은 새로 쓴다. */
function failure(status: number, answer?: unknown) {
  const code =
    status === 400
      ? "VALIDATION_FAILED"
      : typeof answer === "object" && answer !== null && "code" in answer
        ? String(answer.code)
        : "INTERNAL_ERROR";
  return errorResponse(code, "본인 정보를 저장하지 못했습니다", status);
}
