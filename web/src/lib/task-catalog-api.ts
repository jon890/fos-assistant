/**
 * 「추천」 탭의 비서의 제안과 대기 카드의 「이어 하기」 API 를 부른다(task-catalog design 「제안의 하루와 상태(PR3)」, 「할 일 화면의 두 탭(PR9)」).
 * 서버 라우트가 세션의 사용자로 Control Plane 을 부른다(rule-55). 읽기가 실패하면 빈 결과로 보고 탭의 나머지는 그대로 쓴다(스펙 REQ17).
 */
import type { PendingResult } from "./pending-messages";
import type { ResumeResult } from "./briefing-resume";
import { safeSuggestions, type Suggestions } from "./task-catalog";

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
 * 제안을 시작했다고 적고 보낼 목표 글과 단계, 근거 한 줄(옛 제안이면 null)을 받는다. 그날 카드에 없는 제안(제안 하루가 바뀐 뒤 등)이면 `gone`, 그 밖의 실패는 null 이다
 */
export async function startSuggestion(
  id: string,
): Promise<
  { goal: string; steps: string[]; evidence: string | null } | "gone" | null
> {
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
  const row = payload as {
    goal?: unknown;
    steps?: unknown;
    evidence?: unknown;
  } | null;
  if (typeof row?.goal !== "string" || row.goal.trim() === "") return null;
  const steps = Array.isArray(row.steps)
    ? row.steps.filter(
        (step): step is string =>
          typeof step === "string" && step.trim() !== "",
      )
    : [];
  const evidence = typeof row.evidence === "string" ? row.evidence : null;
  return { goal: row.goal, steps, evidence };
}

async function sent(input: string, init: RequestInit): Promise<boolean> {
  try {
    return (await fetch(input, { cache: "no-store", ...init })).ok;
  } catch {
    return false;
  }
}

/** 제안 하나를 숨긴다. `requestKey` 는 숨기기 동작마다 새로 만들어 재전송을 한 사건으로 합친다 */
export function hideSuggestion(
  id: string,
  requestKey: string,
): Promise<boolean> {
  return sent(
    `/api/task-catalog/suggestions/${encodeURIComponent(id)}/hide`,
    post({ requestKey }),
  );
}

/** 화면에 보인 제안의 번호를 적는다. 실패해도 화면에 알리지 않는다. 화면을 떠나는 중에도 보내기가 끊기지 않게 한다 */
export function recordShownSuggestions(ids: string[]): Promise<boolean> {
  return sent("/api/task-catalog/suggestions/shown", {
    ...post({ ids }),
    keepalive: true,
  });
}

/** 제안 하나를 빼 달라고 적는다. 그날 목록에서만 빠지고, 다음 날부터 무엇을 뺄지는 비서가 말뜻으로 정한다 */
export function excludeSuggestion(id: string): Promise<boolean> {
  return sent(
    `/api/task-catalog/suggestions/${encodeURIComponent(id)}/exclude`,
    post(),
  );
}

export function restoreSuggestion(id: string): Promise<boolean> {
  return sent(
    `/api/task-catalog/suggestions/${encodeURIComponent(id)}/restore`,
    post(),
  );
}

/** 대기 카드의 멈춘 일을 이어 한다. 결과는 브리핑의 [이어 하기] 와 같은 모양이다. 실패 문구는 부르는 화면이 정한다 */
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
