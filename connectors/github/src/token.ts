import { fetchWithRetry, readFailure } from "../../core/runtime/retry.ts";
import { RESPONSE_MAX_BYTES, TOKEN_PATTERN } from "./constants.ts";
import { errorClass } from "../../core/runtime/mcp-errors.ts";
import { GithubError } from "./errors.ts";
import {
  clearProxyEnvironment,
  type Env,
} from "../../core/runtime/mcp-runtime.ts";

/** 응답 본문을 상한까지만 읽는다. 넘으면 `RangeError` 다. */
export async function bounded(response: Response): Promise<Uint8Array> {
  const length = Number(response.headers.get("content-length") ?? 0);
  if (Number.isFinite(length) && length > RESPONSE_MAX_BYTES)
    throw new RangeError("too_large");
  if (!response.body) return new Uint8Array();
  const reader = response.body.getReader();
  const parts: Uint8Array[] = [];
  let total = 0;
  try {
    while (true) {
      const next = await reader.read();
      if (next.done) break;
      total += next.value.byteLength;
      if (total > RESPONSE_MAX_BYTES) throw new RangeError("too_large");
      parts.push(next.value);
    }
  } finally {
    reader.releaseLock();
  }
  const result = new Uint8Array(total);
  let offset = 0;
  for (const part of parts) {
    result.set(part, offset);
    offset += part.byteLength;
  }
  return result;
}

/**
 * 지금 쓸 토큰을 읽는다. 단추로 만든 연결은 실행기가 넣은 토큰 통로 주소에서 받고, 직접 입력한 연결은 token 칸을 쓴다.
 * 통로의 401(표식이 틀림)과 404(연결 없음)는 다시 연결할 일이고, 409 와 503 을 포함한 나머지는 잠시 뒤 다시 할 일이다.
 * 끊긴 연결은 Control Plane 이 호출 전에 막는다. 받은 토큰은 파일과 로그에 쓰지 않는다.
 */
export async function readToken(
  env: Env,
  timeout: () => number,
): Promise<string> {
  const passage = env.GITHUB_CONNECTOR_TOKEN_URL?.trim();
  if (!passage) {
    const pasted = env.GITHUB_CONNECTOR_TOKEN?.trim();
    if (!pasted) throw new GithubError("GITHUB_NOT_CONNECTED");
    if (!TOKEN_PATTERN.test(pasted))
      throw new GithubError("GITHUB_UNAUTHORIZED", {
        stage: "token",
        reason: "token_shape",
      });
    return pasted;
  }
  let address: string;
  try {
    const parsed = new URL(passage);
    if (parsed.protocol !== "http:" && parsed.protocol !== "https:")
      throw new TypeError("protocol");
    address = parsed.toString();
  } catch {
    throw new GithubError("GITHUB_UNAVAILABLE", {
      stage: "token",
      reason: "passage_address",
    });
  }
  let response: Response;
  clearProxyEnvironment();
  try {
    response = await fetchWithRetry(address, {
      method: "GET",
      headers: { accept: "application/json" },
      redirect: "error",
      timeoutMs: timeout(),
    });
  } catch (error) {
    if (error instanceof GithubError) throw error;
    throw new GithubError("GITHUB_UNAVAILABLE", {
      stage: "token",
      reason: "transport",
      error_class: errorClass(error),
    });
  }
  if (!response.ok) {
    // 오류 본문에 표식이 들어 있을 수 있어 읽지 않고 연결을 놓는다.
    await response.body?.cancel().catch(() => undefined);
    throw new GithubError(
      response.status === 401 || response.status === 404
        ? "GITHUB_UNAUTHORIZED"
        : "GITHUB_UNAVAILABLE",
      { stage: "token", status: String(response.status), reason: "passage" },
      false,
      readFailure("GET", response),
    );
  }
  let value: unknown;
  try {
    value = JSON.parse(
      new TextDecoder().decode(await bounded(response)),
    )?.access_token;
  } catch (error) {
    throw new GithubError("GITHUB_UNAVAILABLE", {
      stage: "token",
      reason: "malformed_json",
      error_class: errorClass(error),
    });
  }
  if (typeof value !== "string" || !TOKEN_PATTERN.test(value.trim()))
    throw new GithubError("GITHUB_UNAVAILABLE", {
      stage: "token",
      reason: "no_access_token",
    });
  return value.trim();
}
