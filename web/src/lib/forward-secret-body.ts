import { NextResponse } from "next/server";
import { errorResponse } from "@/lib/api-response";
import { forwardControlPlane } from "@/lib/control-plane";
import { readLimited } from "@/lib/handoff-login-route";

/**
 * 본인 정보나 계좌번호가 든 본문을 상한까지 바이트로 읽어 해석하지 않고 그대로 넘기고 비운다. 본문 조각은 로그와 오류 응답에 넣지 않는다.
 *
 * <p>오류는 서버가 준 코드만 옮기고 글은 `message` 가 정한다. 인자는 서버가 준 글이고, 없으면 null 이다.
 */
export async function forwardSecretBody(
  request: Request,
  {
    method,
    path,
    limit,
    message,
  }: {
    method: "POST" | "PATCH";
    path: string;
    /** 본문의 바이트 상한이다 */
    limit: number;
    message(fromServer: string | null): string;
  },
): Promise<Response> {
  function failure(status: number, answer?: unknown) {
    const given = (answer ?? {}) as { code?: unknown; message?: unknown };
    const code =
      status === 400
        ? "VALIDATION_FAILED"
        : given.code === undefined
          ? "INTERNAL_ERROR"
          : String(given.code);
    const text = typeof given.message === "string" ? given.message : null;
    return errorResponse(code, message(text), status);
  }

  const body = await readLimited(request, limit).catch(() => null);
  if (body === null || body.byteLength === 0) return failure(400);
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
    if (response.ok) return NextResponse.json(await response.json());
    return failure(response.status, await response.json().catch(() => null));
  } catch {
    return failure(502);
  } finally {
    body.fill(0);
  }
}
