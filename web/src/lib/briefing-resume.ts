/**
 * 아침 브리핑 답의 멈춘 일 줄에 있는 [이어 하기] 를 부른다(resume-yesterday 설계 「이어 하기 API(PR2)」, 「화면(PR2)」).
 *
 * 서버가 그 일의 멈춤을 다시 판정해 살아 있는 카드(`LIVE`), 기본 대화에 다시 시킨 대기 줄(`RESUMED`), 이미 풀린 까닭 가운데 하나로 답한다.
 */
import type { PendingQueue, PendingResult } from "./pending-messages.ts";

export type ResumeOutcome =
  "LIVE" | "RESUMED" | "ALREADY_RUNNING" | "STOPPED" | "FINISHED";

/** 살아 있는 카드다. 종류에 맞는 칸만 찬다. `question` 의 `id` 는 물은 실행 번호다 */
export type ResumeTarget = {
  kind: "approval" | "handoff" | "ask" | "question";
  id: string | null;
  messageId: number | null;
  askIndex: number | null;
};

/** `LIVE` 만 `conversationId`, `defaultChat`, `target` 이 차고 `RESUMED` 만 `queue` 가 찬다 */
export type ResumeResult = {
  outcome: ResumeOutcome;
  conversationId?: string;
  defaultChat?: boolean;
  target?: ResumeTarget;
  queue?: PendingQueue;
};

/** 화면이 그 줄 아래 보이는 실패 문구다. 서버의 글 대신 이 문구를 쓴다 */
export const RESUME_FAILED = "이어 하지 못했어요. 다시 눌러 주세요";

const NOTICES: Partial<Record<ResumeOutcome, string>> = {
  ALREADY_RUNNING: "이미 이어 가고 있어요",
  STOPPED: "그만둔 일이에요",
  FINISHED: "이미 끝난 일이에요",
};

/** 이미 풀린 일의 문구다. 카드로 가거나 다시 시킨 결과와 모르는 결과는 null 이다 */
export function resumeNotice(outcome: string): string | null {
  return NOTICES[outcome as ResumeOutcome] ?? null;
}

/** 요청이 닿지 못하면 `NETWORK`, 실패 응답이면 본문의 `code` 로 돌려준다. 문구는 부르는 화면이 정한다 */
export async function resumeBriefing(
  messageId: number,
  itemId: string,
): Promise<PendingResult<ResumeResult>> {
  try {
    const response = await fetch("/api/briefing/resume", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ messageId, itemId }),
      cache: "no-store",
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
