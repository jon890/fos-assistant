import type { components } from "../../build/contracts/control-plane.ts";
import { describeFailure } from "../components/error-message.ts";

/** 화면이 읽은 뒤 기억이 바뀌었다는 오류 코드다. */
export const MEMORY_REVISION_CONFLICT = "MEMORY_REVISION_CONFLICT";

/** 실패하면 사용자에게 보일 문구와 오류 코드를 함께 돌려준다. 코드가 없으면 요청이 닿지 못한 것이다. */
export type MemoryApiResult<T> =
  | { ok: true; data: T }
  | { ok: false; message: string; code: string | null };

async function failure(response: Response): Promise<MemoryApiResult<never>> {
  // describeFailure 가 본문을 읽으므로 코드를 먼저 복제본에서 꺼낸다.
  const payload = (await response
    .clone()
    .json()
    .catch(() => null)) as { code?: unknown } | null;
  return {
    ok: false,
    message: await describeFailure(response),
    code: typeof payload?.code === "string" ? payload.code : null,
  };
}

export async function memoryRequest<T>(
  path: string,
  fallback: string,
  init?: { method: string; body?: unknown },
): Promise<MemoryApiResult<T>> {
  try {
    const response = await fetch(path, {
      method: init?.method ?? "GET",
      headers:
        init?.body === undefined
          ? undefined
          : { "Content-Type": "application/json" },
      body: init?.body === undefined ? undefined : JSON.stringify(init.body),
      cache: "no-store",
    });
    if (!response.ok) return await failure(response);
    // 지우기는 본문 없이 성공한다.
    const text = await response.text();
    return { ok: true, data: (text === "" ? null : JSON.parse(text)) as T };
  } catch {
    return { ok: false, message: fallback, code: null };
  }
}

/** 기억 화면이 부르는 요청이다. 응답을 읽고 오류를 보이는 일은 화면이 맡는다. */

export function fetchMemories(): Promise<Response> {
  return fetch("/api/memories", { cache: "no-store" });
}

export function createMemory(input: {
  scope: string;
  title: FormDataEntryValue | null;
  content: FormDataEntryValue | null;
  alwaysInject: boolean;
}): Promise<Response> {
  return fetch("/api/memories", {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify(input),
  });
}

/**
 * 기억을 고친다. `expectedRevision` 은 고치는 칸을 연 때의 버전 번호다. 그사이 기억이 바뀌었으면 코드가 `MEMORY_REVISION_CONFLICT` 이고, 쓰던
 * 글을 옮기고 최신 내용을 보는 법을 안내한다.
 */
export async function updateMemory(
  id: number,
  input: components["schemas"]["UpdateMemoryRequest"],
): Promise<MemoryApiResult<components["schemas"]["MemoryView"]>> {
  const result = await memoryRequest<components["schemas"]["MemoryView"]>(
    `/api/memories/${id}`,
    "기억을 고치지 못했어요.",
    { method: "PATCH", body: input },
  );
  return !result.ok && result.code === MEMORY_REVISION_CONFLICT
    ? {
        ...result,
        message:
          "그사이 기억이 바뀌었어요. 쓰던 글을 복사하고 취소를 누르면 최신 내용이 보여요.",
      }
    : result;
}

export function deleteMemory(id: number): Promise<Response> {
  return fetch(`/api/memories/${id}`, { method: "DELETE" });
}
