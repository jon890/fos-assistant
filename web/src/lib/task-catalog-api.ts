/**
 * 맡길 일 탭의 맞춤 카드 API 를 부른다(task-catalog design 「이어 하기(PR3)」, 「제안의 하루와 상태(PR3)」). 서버 라우트가 세션의 사용자로
 * Control Plane 을 부른다(rule-55). 읽기가 실패하면 빈 결과로 보고 탭의 나머지는 그대로 쓴다(스펙 REQ17).
 */
import type { PendingResult } from "./pending-messages";
import type { ResumeResult } from "./briefing-resume";
import {
  safeResumeCards,
  safeSuggestions,
  type ResumeCard,
  type Suggestions,
} from "./task-catalog";

const NO_SUGGESTIONS: Suggestions = { state: "NONE", cards: [] };

async function readJson(
  input: string,
  init?: RequestInit,
): Promise<unknown | null> {
  try {
    const response = await fetch(input, { cache: "no-store", ...init });
    return response.ok ? await response.json() : null;
  } catch {
    return null;
  }
}

function post(body?: unknown): RequestInit {
  return body === undefined
    ? { method: "POST" }
    : {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify(body),
      };
}

/** 그 순간의 하다 만 일이다. 읽지 못하면 빈 목록이다 */
export async function fetchResumeCards(): Promise<ResumeCard[]> {
  return safeResumeCards(await readJson("/api/task-catalog/resume"));
}

/** 탭을 열 때 한 번 보내는 준비 요청이다. 그날 제안이 없거나 실패했으면 서버가 실행을 연다 */
export async function prepareSuggestions(): Promise<Suggestions> {
  const payload = await readJson(
    "/api/task-catalog/suggestions/prepare",
    post(),
  );
  return payload === null ? NO_SUGGESTIONS : safeSuggestions(payload);
}

/** 그날 제안의 상태만 읽는다. 실행을 열지 않는다 */
export async function fetchSuggestions(): Promise<Suggestions> {
  const payload = await readJson("/api/task-catalog/suggestions");
  return payload === null ? NO_SUGGESTIONS : safeSuggestions(payload);
}

/**
 * 제안을 시작했다고 적고 보낼 목표 글과 단계를 받는다. 그날 카드에 없는 제안(제안 하루가 바뀐 뒤 등)이면 `gone`, 그 밖의 실패는 null 이다
 */
export async function startSuggestion(
  id: string,
): Promise<{ goal: string; steps: string[] } | "gone" | null> {
  let payload: unknown;
  try {
    const response = await fetch(
      `/api/task-catalog/suggestions/${encodeURIComponent(id)}/start`,
      { cache: "no-store", method: "POST" },
    );
    if (response.status === 404) return "gone";
    if (!response.ok) return null;
    payload = await response.json();
  } catch {
    return null;
  }
  const row = payload as { goal?: unknown; steps?: unknown } | null;
  if (typeof row?.goal !== "string" || row.goal.trim() === "") return null;
  const steps = Array.isArray(row.steps)
    ? row.steps.filter(
        (step): step is string =>
          typeof step === "string" && step.trim() !== "",
      )
    : [];
  return { goal: row.goal, steps };
}

async function sent(input: string, init: RequestInit): Promise<boolean> {
  try {
    return (await fetch(input, { cache: "no-store", ...init })).ok;
  } catch {
    return false;
  }
}

/** 카드 하나를 숨기거나 되돌린다. `requestKey` 는 숨기기 동작마다 새로 만들어 재전송을 한 사건으로 합친다 */
export function hideCard(
  kind: "resume" | "suggestion",
  id: string,
  requestKey: string,
): Promise<boolean> {
  return kind === "resume"
    ? sent("/api/task-catalog/resume/hide", post({ id, requestKey }))
    : sent(
        `/api/task-catalog/suggestions/${encodeURIComponent(id)}/hide`,
        post({ requestKey }),
      );
}

export function restoreCard(
  kind: "resume" | "suggestion",
  id: string,
): Promise<boolean> {
  return kind === "resume"
    ? sent("/api/task-catalog/resume/restore", post({ id }))
    : sent(
        `/api/task-catalog/suggestions/${encodeURIComponent(id)}/restore`,
        post(),
      );
}

/** 하다 만 일을 이어 한다. 결과는 브리핑의 [이어 하기] 와 같은 모양이다. 실패 문구는 부르는 화면이 정한다 */
export async function resumeCatalogStop(
  id: string,
): Promise<PendingResult<ResumeResult>> {
  try {
    const response = await fetch("/api/task-catalog/resume", {
      cache: "no-store",
      ...post({ id }),
    });
    const payload: unknown = await response.json().catch(() => null);
    if (response.ok && payload !== null)
      return { ok: true, data: payload as ResumeResult };
    const failure = (payload ?? {}) as { code?: unknown };
    return {
      ok: false,
      code: typeof failure.code === "string" ? failure.code : "INTERNAL_ERROR",
      message: "",
    };
  } catch {
    return { ok: false, code: "NETWORK", message: "" };
  }
}
