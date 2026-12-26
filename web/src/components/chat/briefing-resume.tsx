"use client";

import { AnswerPlaceProvider } from "./answer-links";
import {
  createContext,
  useCallback,
  useContext,
  useEffect,
  useInsertionEffect,
  useRef,
  useState,
  type ReactNode,
} from "react";
import { Button } from "@/components/ui/button";
import { describeError } from "@/components/error-message";
import {
  RESUME_FAILED,
  resumeBriefing,
  resumeNotice,
  type ResumeResult,
} from "@/lib/briefing-resume";
import type { PendingResult } from "@/lib/pending-messages";
import { CATALOG_RESUME_KEY } from "@/lib/task-catalog";
import { ResultTodosProvider } from "./result-todos";
import { RunWritesProvider } from "./run-writes";
import { scrollToFlowTodo } from "./todo-entry-focus";
import type { PendingQueueControl } from "./use-pending-queue";
import type { MessagePaging } from "./use-message-pages";

export type ResumeBriefing = (
  messageId: number,
  itemId: string,
) => Promise<PendingResult<ResumeResult>>;

const BriefingResumeContext = createContext<ResumeBriefing | null>(null);

/** 결과 메시지가 이어서 하기를 부르는 함수다. 기본 대화를 쓸 수 없으면 null 이다 */
export function useResume(): ResumeBriefing | null {
  return useContext(BriefingResumeContext);
}

/** 할 일의 「지금 하기」 가 시작한 대화를 이 화면이 보고 있으면 대기 줄과 답을 받고 참을 준다. 다른 대화면 거짓이다 */
type StartedInChat = (conversationId: string) => Promise<boolean>;

const StartedInChatContext = createContext<StartedInChat>(() =>
  Promise.resolve(false),
);

/** 대화 화면 밖(「할 일」 보드)에서는 늘 거짓이라 부르는 쪽이 그 대화로 옮긴다 */
export function useStartedInChat(): StartedInChat {
  return useContext(StartedInChatContext);
}

/**
 * 메시지 목록의 답 줄에 넘기는 값이다. 결과 메시지 아래 할 일 카드(`ResultTodosProvider`), 할 일의 「지금 하기」 뒤 처리, 아침 브리핑의 [이어 하기]
 * (resume-yesterday 설계 「화면(PR2)」), 답 안의 대화 링크가 갈 자리(`AnswerPlaceProvider`), 예약 작업이 한 일의 되돌리기와 다시 읽기(`RunWritesProvider`)다. 메시지 목록의 속성을 늘리지 않으려고 context 로 넘긴다. `resume` 이 없으면 `resume` 속성이 있어도
 * 단추를 그리지 않는다.
 */
export function AnswerRowContexts({
  todos,
  resume,
  startedInChat,
  conversationId,
  onOpenPlace,
  setDraft,
  retryRunWrites,
  children,
}: {
  todos: Parameters<typeof ResultTodosProvider>[0]["value"];
  resume: ResumeBriefing | null;
  startedInChat: StartedInChat;
  conversationId: string | null;
  onOpenPlace(messageId: number): void;
  /** 이어 쓸 수 없는 대화면 null 이다 */
  setDraft: Parameters<typeof RunWritesProvider>[0]["setDraft"];
  retryRunWrites(runId: string): void;
  children: ReactNode;
}) {
  return (
    <ResultTodosProvider value={todos}>
      <BriefingResumeContext.Provider value={resume}>
        <StartedInChatContext.Provider value={startedInChat}>
          <AnswerPlaceProvider
            conversationId={conversationId}
            onOpen={onOpenPlace}
          >
            <RunWritesProvider setDraft={setDraft} retry={retryRunWrites}>
              {children}
            </RunWritesProvider>
          </AnswerPlaceProvider>
        </StartedInChatContext.Provider>
      </BriefingResumeContext.Provider>
    </ResultTodosProvider>
  );
}

/**
 * [이어 하기] 를 부르는 함수다. 아침 브리핑의 멈춘 일 줄은 기본 대화를 쓸 수 있을 때만 이어 하므로 `enabled` 가 거짓이면 null 이다.
 * 다시 시켰으면 응답의 대기 줄로 대기 말풍선을 바꾸고(지난 선택 카드의 답을 대기 줄에 넣을 때와 같은 길), 살아 있는 카드면 그 카드로 간다.
 * 함수는 한 번 만들어 두고 마지막으로 그린 대기 줄과 메시지 페이지를 쓴다. 그릴 때마다 줄마다의 단추가 다시 그려지지 않게 한다.
 */
export function useResumeBriefing(
  enabled: boolean,
  pending: PendingQueueControl,
  paging: MessagePaging,
): ResumeBriefing | null {
  const latest = useRef({ pending, paging });
  useInsertionEffect(() => {
    latest.current = { pending, paging };
  });
  const run = useCallback<ResumeBriefing>(async (messageId, itemId) => {
    const result = await latest.current.pending.adopt(
      () => resumeBriefing(messageId, itemId),
      (data) => data.queue,
    );
    if (result.ok)
      goToLiveCard(result.data, answerOpener(latest.current.paging));
    return result;
  }, []);
  return enabled ? run : null;
}

/**
 * 이 대화에서 할 일의 「지금 하기」 를 눌렀을 때 저장된 대기 줄을 다시 읽어 대기 말풍선을 그리고, 이미 열린 turn 이면 그 답을 받는다. 시작
 * 응답에는 대기 줄이 없어 승인의 「다시 시도」 와 같은 순서를 쓴다.
 */
export function useFollowUpStarted(
  conversationId: string | null,
  reloadPending: () => Promise<void>,
  followServerTurn: (conversationId: string) => Promise<void>,
): StartedInChat {
  const latest = useRef({ conversationId, reloadPending, followServerTurn });
  useInsertionEffect(() => {
    latest.current = { conversationId, reloadPending, followServerTurn };
  });
  return useCallback(async (started) => {
    if (latest.current.conversationId !== started) return false;
    await latest.current.reloadPending();
    await latest.current.followServerTurn(started);
    return true;
  }, []);
}

/** 선택 카드가 든 답을 받지 않았으면 주변을 받아 열고 그 답과 카드로 간다 */
function answerOpener(pages: MessagePaging) {
  return (id: number, askIndex: number | null) => {
    void pages.moveTo({ messageId: id }, { notify: false }).then((result) => {
      if (result === "moved" && askIndex !== null) seekAskCard(id, askIndex);
    });
  };
}

/** 탭이 넘긴 카드를 다시 찾는 간격과 횟수다. 10초까지 찾는다 */
const CATALOG_SEEK_MS = 250;
const CATALOG_SEEK_TRIES = 40;

/**
 * 할 일 보드 대기 카드의 「이어 하기」 가 넘긴 살아 있는 카드로 간다(task-catalog spec REQ33). 탭 사이 저장소의 결과를 처음 읽기를 마친 뒤(`ready`) 한 번 꺼내
 * 지우고 브리핑의 [이어 하기] 와 같은 함수로 간다. 저장소를 막은 브라우저는 대화 맨 아래에 머문다.
 */
export function useCatalogResumeEntry(ready: boolean, paging: MessagePaging) {
  const taken = useRef(false);
  // 메시지 페이지는 그릴 때마다 새 객체라, 찾는 동안 다시 그려져도 타이머가 끊기지 않게 마지막 값을 ref 로 읽는다.
  const latestPaging = useRef(paging);
  useInsertionEffect(() => {
    latestPaging.current = paging;
  });
  const pending = useRef<{ frame: number; timer?: number }>({ frame: 0 });
  // 찾기의 수명은 화면의 수명이다. 다시 그리기나 `ready` 가 바뀌어도 멈추지 않고 화면을 떠날 때만 멈춘다.
  useEffect(() => {
    const current = pending.current;
    return () => {
      window.cancelAnimationFrame(current.frame);
      window.clearTimeout(current.timer);
    };
  }, []);
  useEffect(() => {
    if (!ready || taken.current) return;
    taken.current = true;
    let saved: string | null = null;
    try {
      saved = sessionStorage.getItem(CATALOG_RESUME_KEY);
      if (saved !== null) sessionStorage.removeItem(CATALOG_RESUME_KEY);
    } catch {
      return;
    }
    if (saved === null) return;
    let result: ResumeResult;
    try {
      result = JSON.parse(saved) as ResumeResult;
    } catch {
      return;
    }
    // 승인과 넘기기 목록은 메시지보다 늦게 올 수 있다. 찾을 때까지 잠시 간격을 두고 다시 찾는다.
    let tries = 0;
    const seek = () => {
      const last = tries === CATALOG_SEEK_TRIES - 1;
      if (goToLiveCard(result, answerOpener(latestPaging.current), last))
        return;
      if (++tries < CATALOG_SEEK_TRIES)
        pending.current.timer = window.setTimeout(seek, CATALOG_SEEK_MS);
    };
    // 목록이 맨 아래에 붙은 다음 그림에서 찾는다.
    pending.current.frame = window.requestAnimationFrame(seek);
  }, [ready]);
}

/**
 * 메시지 목록이 그 답으로 옮긴 뒤(줄에 강조 표시가 붙은 뒤) 그 순번의 선택 카드로 한 번 더 간다. 목록이 답 가운데로 옮기기 전에 카드로 가면
 * 목록이 다시 답 가운데로 끌어오기 때문이다. 1초 안에 옮기지 않으면 답 자리에 둔다.
 */
function seekAskCard(messageId: number, askIndex: number, frames = 60) {
  const row = document.querySelector<HTMLElement>(
    `[data-testid="message-scroll"] [data-message-id="${messageId}"]`,
  );
  if (row?.dataset.highlight === "true") {
    scrollToFlowTodo(null, { message: messageId, askIndex });
    return;
  }
  if (frames > 0)
    window.requestAnimationFrame(() =>
      seekAskCard(messageId, askIndex, frames - 1),
    );
}

/**
 * 살아 있는 카드로 간다. 그 카드를 찾았으면(선택 카드는 답을 열었으면) 참이다. 기본 대화 밖이면 "다른 대화에서 기다리는 것" 의 그 대화 줄로, 선택 카드는 받지 않은 앞 기록이어도 그 카드가 든 답을 열어
 * 답하지 않은 첫 카드로, 맡은 에이전트의 질문은 그 질문 카드로 간다. 승인은 그 카드로 스크롤만 하고 결정하지 않는다(resume-yesterday 스펙 REQ6).
 */
export function goToLiveCard(
  result: ResumeResult,
  openAnswer: (messageId: number, askIndex: number | null) => void,
  /** 질문 카드를 찾지 못했을 때 대화 흐름의 첫 카드로 갈지다. 다시 찾을 쪽은 마지막에만 간다 */
  fallback = true,
): boolean {
  // 화면에 메시지 목록은 기본 대화 하나뿐이라 대화 번호 없이 찾는다.
  const conversationId = null;
  const target = result.target;
  if (result.outcome !== "LIVE" || !target) return true;
  if (result.defaultChat === false && result.conversationId) {
    return scrollToFlowTodo(conversationId, {
      elsewhere: result.conversationId,
    });
  } else if (target.kind === "ask" && target.messageId !== null) {
    openAnswer(target.messageId, target.askIndex);
    return true;
  } else if (target.kind === "approval" && target.id !== null) {
    return scrollToFlowTodo(conversationId, { approval: target.id });
  } else if (target.kind === "handoff" && target.id !== null) {
    return scrollToFlowTodo(conversationId, { handoff: target.id });
  } else if (target.kind === "question" && target.id !== null) {
    // 질문 카드가 화면에 없으면(접힌 일 카드 등) 대화 흐름의 첫 카드로 간다.
    if (scrollToFlowTodo(conversationId, { question: target.id })) return true;
    if (fallback) scrollToFlowTodo(conversationId);
    return false;
  }
  return scrollToFlowTodo(conversationId);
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
