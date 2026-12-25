/**
 * 아침 브리핑 답의 멈춘 일 줄에 있는 [이어 하기] 와 지켜보기 결과 메시지의 [이어서 하기] 를 부른다(resume-yesterday 설계 「이어 하기 API(PR2)」, 「화면(PR2)」).
 *
 * 서버가 그 일의 멈춤을 다시 판정해 살아 있는 카드(`LIVE`), 기본 대화에 다시 시킨 대기 줄(`RESUMED`), 이미 풀린 까닭 가운데 하나로 답한다.
 */
import type { components } from "@/lib/contracts/generated/control-plane";
import type { PendingResult } from "./pending-messages.ts";

export type ResumeResult = components["schemas"]["ResumeView"];
type ResumeRequest = components["schemas"]["ResumeRequest"];
type ResumeOutcome = ResumeResult["outcome"];

/** 화면이 그 줄 아래 보이는 실패 문구다. 서버의 글 대신 이 문구를 쓴다 */
export const RESUME_FAILED = "이어 하지 못했어요. 다시 눌러 주세요";

/** 브리핑 항목 대신 지켜보기 결과 메시지를 이어서 하라는 값이다. 브리핑 항목 번호(`r1`)와 겹치지 않는다 */
export const WATCH_RESUME = "watch";

const NOTICES: Partial<Record<ResumeOutcome, string>> = {
  ALREADY_RUNNING: "이미 이어 가고 있어요",
  STOPPED: "그만둔 일이에요",
  FINISHED: "이미 끝난 일이에요",
  REQUEST_GONE:
    "처음 부탁한 메시지가 없어 이어서 하지 못해요. 무엇을 할지 대화에 다시 말해 주세요",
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
    const response =
      itemId === WATCH_RESUME
        ? await fetch(`/api/tasks/watch-results/${messageId}/resume`, {
            method: "POST",
            cache: "no-store",
          })
        : await fetch("/api/briefing/resume", {
            method: "POST",
            headers: { "Content-Type": "application/json" },
            body: JSON.stringify({ messageId, itemId } satisfies ResumeRequest),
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
