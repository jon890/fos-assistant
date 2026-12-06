"use client";

import {
  createContext,
  useContext,
  useRef,
  useState,
  type ReactNode,
} from "react";
import { Button } from "@/components/ui/button";
import { describeError } from "@/components/error-message";
import {
  RESUME_FAILED,
  resumeNotice,
  type ResumeResult,
} from "@/lib/briefing-resume";
import type { PendingResult } from "@/lib/pending-messages";
import type { ReplyQuote } from "./ask-replies";
import { scrollToFlowTodo } from "./todo-entry-focus";

export type ResumeBriefing = (
  messageId: number,
  itemId: string,
) => Promise<PendingResult<ResumeResult>>;

const BriefingResumeContext = createContext<ResumeBriefing | null>(null);

/**
 * 아침 브리핑 답의 [이어 하기] 를 결과 카드에 넘긴다(resume-yesterday 설계 「화면(PR2)」). 메시지 목록의 속성을 늘리지 않으려고 context 로 넘긴다.
 * 기본 대화를 쓸 수 있을 때만 값을 준다. 값이 없으면 `resume` 속성이 있어도 단추를 그리지 않는다.
 */
export function BriefingResumeProvider({
  value,
  children,
}: {
  value: ResumeBriefing | null;
  children: ReactNode;
}) {
  return (
    <BriefingResumeContext.Provider value={value}>
      {children}
    </BriefingResumeContext.Provider>
  );
}

/**
 * 살아 있는 카드로 간다. 기본 대화 밖이면 "다른 대화에서 기다리는 것" 의 그 대화 줄로, 선택 카드는 원래 답을 열어 그 카드로 간다.
 * 승인은 그 카드로 스크롤만 하고 결정하지 않는다(resume-yesterday 스펙 REQ6).
 */
export function goToLiveCard(
  result: ResumeResult,
  conversationId: string | null,
  jumpTo: (messageId: number, card?: ReplyQuote) => void,
): void {
  const target = result.target;
  if (result.outcome !== "LIVE" || !target) return;
  if (result.defaultChat === false && result.conversationId) {
    scrollToFlowTodo(conversationId, { elsewhere: result.conversationId });
    return;
  }
  if (target.kind === "ask" && target.messageId !== null) {
    jumpTo(target.messageId, {
      view: {
        messageId: target.messageId,
        role: "ASSISTANT",
        excerpt: "",
        available: true,
        images: [],
      },
      askIndex: target.askIndex,
      text: "",
    });
    return;
  }
  if (target.kind === "approval" && target.id !== null) {
    scrollToFlowTodo(conversationId, { approval: target.id });
  } else if (target.kind === "handoff" && target.id !== null) {
    scrollToFlowTodo(conversationId, { handoff: target.id });
  } else {
    scrollToFlowTodo(conversationId);
  }
}

/** 결과에 맞는 그 줄 아래 문구다. 카드로 갔거나 다시 시켰으면 null 이다 */
export function resumeNoticeOf(
  result: PendingResult<ResumeResult>,
): string | null {
  if (result.ok) return resumeNotice(result.data.outcome);
  return result.code === "PENDING_QUEUE_FULL"
    ? describeError(result.code, RESUME_FAILED)
    : RESUME_FAILED;
}

/**
 * 멈춘 일 줄의 [이어 하기] 단추와 그 줄 아래 문구다. 넓은 폭은 줄 오른쪽, 좁은 폭은 문장 아래에 놓인다.
 *
 * 누르면 응답이 올 때까지 단추를 끄고 같은 단추의 두 번째 누름은 요청을 내지 않는다. 서버도 브리핑 줄 잠금으로 막는다.
 * 카드로 가거나 다시 시켰으면 다시 켠다. 이미 풀린 일이면 끈 채로 둔다.
 */
export function ResumeControls({
  messageId,
  itemId,
  indented,
}: {
  messageId: number | undefined;
  itemId: string | null;
  /** 줄 앞에 이모지 동그라미가 있다. 좁은 폭에서 단추를 문장 첫 글자에 맞춘다 */
  indented: boolean;
}) {
  const resume = useContext(BriefingResumeContext);
  const pressing = useRef(false);
  const [busy, setBusy] = useState(false);
  const [settled, setSettled] = useState(false);
  const [notice, setNotice] = useState<string | null>(null);
  if (resume === null || messageId === undefined || itemId === null)
    return null;

  async function press(run: ResumeBriefing, message: number, item: string) {
    if (pressing.current) return;
    pressing.current = true;
    setBusy(true);
    setNotice(null);
    try {
      const result = await run(message, item);
      setNotice(resumeNoticeOf(result));
      setSettled(result.ok && resumeNotice(result.data.outcome) !== null);
    } finally {
      pressing.current = false;
      setBusy(false);
    }
  }

  return (
    <>
      <div
        className={`basis-full sm:basis-auto sm:shrink-0 ${indented ? "pl-12 sm:pl-0" : ""}`}
      >
        <Button
          type="button"
          variant="outline"
          className="min-h-11"
          data-testid="resume-button"
          disabled={busy || settled}
          onClick={() => void press(resume, messageId, itemId)}
        >
          이어 하기
        </Button>
      </div>
      {notice !== null ? (
        <p
          data-testid="resume-notice"
          role="status"
          className={`basis-full text-sm text-foreground-soft ${indented ? "pl-12" : ""}`}
        >
          {notice}
        </p>
      ) : null}
    </>
  );
}
