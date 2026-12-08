"use client";

import {
  useCallback,
  useEffect,
  useRef,
  useState,
  type RefObject,
} from "react";
import { describeFailure } from "@/components/error-message";
import { openBrowserScreen, sendScreenInput } from "@/lib/browser-api";
import { readEventStream } from "@/lib/stream";
import type { SseEvents } from "@/lib/contracts/generated/sse-events";
import { resizeFor, type ScreenInput } from "@/components/browser/screen-input";

type ScreenEvent = SseEvents["GET /api/v1/browser/screen"];
type ScreenEventData<Name extends ScreenEvent["event"]> = Extract<
  ScreenEvent,
  { event: Name }
>["data"];

export type Frame = ScreenEventData<"frame">;
export type ScreenTab = ScreenEventData<"tabs">[number];

/**
 * 브라우저의 잠금 상태다. `human` 은 사람이 「직접 할게요」 로 쥐었는가, `approved` 는 쥔 탭을 보는 동안 승인한 실행이 도는가다.
 * 뜻은 `docs/features/browser/browser-cowork/design.md` 의 「PR3 사람 잠금」 이 갖는다.
 */
export type ScreenHold = ScreenEventData<"hold">;

/**
 * 브라우저의 주인이다. 서버의 `owner` 사건이고, 오지 않으면(옛 서버) null 이다.
 * 뜻은 `docs/features/browser/browser-lock/design.md` 의 「PR2 화면과 API」 가 갖는다.
 */
export type ScreenOwnerEvent = ScreenEventData<"owner">;

const NO_HOLD: ScreenHold = { human: false, approved: false };

/** 붙은 탭에 뜬 확인 창이다. 사이트가 띄운 글을 그대로 보인다. */
export type ScreenDialogView = Required<
  Pick<ScreenEventData<"dialog">, "type" | "message">
>;

/** `closed` 없이 끊긴 SSE 를 다시 열기 전에 기다리는 시간이다. 연이어 이만큼 실패하면 닫는다. */
const RECONNECT_MS = [1_000, 2_000, 4_000];

const CLOSED: Record<string, string> = {
  replaced: "다른 창에서 화면을 열었어요.",
  stopped: "브라우저가 꺼졌어요.",
  timeout: "오래 쓰지 않아 화면을 닫았어요.",
};
const LOST = "화면 연결이 끊겼어요. 다시 열어 주세요.";

/**
 * 로그인 화면 SSE 의 수명과 입력 전송이다. 동작은 `docs/features/browser/user-browser/flow.md` 의 「로그인 화면」 이 갖는다.
 * 시작 주소는 첫 연결에만 쓴다. 다시 열 때는 지금 탭을 그대로 본다.
 */
export function useScreenStream({
  startUrl,
  startTab = null,
  followAgent = false,
  onOpen,
  onTabs,
  areaRef,
  addressRef,
  setAddress,
}: {
  startUrl: string | null;
  /** 첫 연결의 첫 탭 목록에 있으면 그 탭으로 옮긴다. 화면 넘기기 카드가 가리킨 탭이다. */
  startTab?: string | null;
  /** 첫 연결에서 에이전트가 쥔 첫 탭으로 한 번 옮긴다. 쥔 탭이 아직 없으면 처음 보일 때 옮긴다. 「에이전트 화면 보기」 가 쓴다. */
  followAgent?: boolean;
  onOpen: () => void;
  /** SSE 의 `tabs` 사건을 받을 때마다 그 목록을 알린다. 초기값과 다시 열 때 비우는 것은 알리지 않는다. */
  onTabs?: (tabs: ScreenEventData<"tabs">) => void;
  areaRef: RefObject<HTMLDivElement | null>;
  addressRef: RefObject<HTMLInputElement | null>;
  setAddress: (url: string) => void;
}) {
  const [attempt, setAttempt] = useState(0);
  const [frame, setFrame] = useState<Frame | null>(null);
  const [tabs, setTabs] = useState<ScreenEventData<"tabs">>([]);
  const [closed, setClosed] = useState<string | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const [dialog, setDialog] = useState<ScreenDialogView | null>(null);
  const [hold, setHold] = useState<ScreenHold>(NO_HOLD);
  const [owner, setOwner] = useState<ScreenOwnerEvent | null>(null);
  /** 받은 `owner` 사건 수다. 「직접 할게요」, 「돌려주기」 의 응답이 그 사이 온 더 새로운 사건을 덮지 않게 한다. */
  const ownerSeq = useRef(0);
  /** 열린 연결이 있을 때만 참이다. 끊긴 동안의 입력은 버린다. */
  const open = useRef(false);
  /** 연결마다 하나씩 늘린다. 앞 연결에 보낸 입력의 오류는 화면을 닫지 않는다. */
  const generation = useRef(0);
  const stream = useRef<AbortController | null>(null);
  const queue = useRef<Promise<void>>(Promise.resolve());
  const sentSize = useRef("");
  // 렌더마다 바뀌는 함수를 연결 effect 의 의존 목록에 넣지 않으려고 ref 로 읽는다.
  const onTabsRef = useRef(onTabs);
  useEffect(() => {
    onTabsRef.current = onTabs;
  }, [onTabs]);

  const close = useCallback((message: string) => {
    open.current = false;
    stream.current?.abort();
    setClosed(message);
  }, []);

  // 누름과 뗌의 순서가 바뀌지 않게 입력은 한 줄로 보낸다.
  const send = useCallback(
    (input: ScreenInput) => {
      if (!open.current) return;
      const sentIn = generation.current;
      const current = () => open.current && sentIn === generation.current;
      queue.current = queue.current.then(async () => {
        if (!current()) return;
        try {
          const response = await sendScreenInput(input);
          if (response.ok) return;
          const message = await describeFailure(response);
          if (!current()) return;
          if (response.status === 409) close(message);
          else setNotice(message);
        } catch {
          if (current())
            setNotice("입력을 보내지 못했어요. 잠시 뒤 다시 해 주세요.");
        }
      });
    },
    [close],
  );

  const resize = useCallback(() => {
    const width = areaRef.current?.clientWidth ?? 0;
    const height = areaRef.current?.clientHeight ?? 0;
    const size = `${width}:${height}`;
    if (
      !open.current ||
      width === 0 ||
      height === 0 ||
      size === sentSize.current
    )
      return;
    sentSize.current = size;
    send(resizeFor(width, height));
  }, [areaRef, send]);

  useEffect(() => {
    const controller = new AbortController();
    stream.current = controller;
    const wait = (ms: number) =>
      new Promise<void>((resolve) => {
        const timer = window.setTimeout(resolve, ms);
        controller.signal.addEventListener(
          "abort",
          () => {
            window.clearTimeout(timer);
            resolve();
          },
          { once: true },
        );
      });
    let wantedTab = attempt === 0 ? startTab : null;
    let wantAgent = attempt === 0 && followAgent;
    const onEvent = (message: ScreenEvent) => {
      if (message.event === "frame") setFrame(message.data);
      else if (message.event === "hold") {
        setHold({
          human: message.data.human,
          approved: message.data.approved,
        });
      } else if (message.event === "owner") {
        ownerSeq.current += 1;
        setOwner(message.data);
      } else if (message.event === "dialog") {
        setDialog(
          message.data.open
            ? {
                type: message.data.type ?? "alert",
                message: message.data.message ?? "",
              }
            : null,
        );
      } else if (message.event === "tabs") {
        const next = message.data;
        setTabs(next);
        onTabsRef.current?.(next);
        // 가리킨 탭은 처음 받은 목록에서 한 번만 찾는다. 없으면(닫혔거나 브라우저를 다시 켬) 지금 탭에 머문다.
        const wanted = next.find((tab) => tab.id === wantedTab);
        wantedTab = null;
        if (wanted && !wanted.active) send({ type: "tab", id: wanted.id });
        // `/json/list` 는 마지막으로 활동한 탭부터 오므로 쥔 첫 탭이 에이전트가 지금 일하는 탭이다.
        const agentTab = wantAgent ? next.find((tab) => tab.agent) : undefined;
        if (agentTab) {
          wantAgent = false;
          if (!agentTab.active) send({ type: "tab", id: agentTab.id });
        }
        const active = next.find((tab) => tab.active);
        if (active && document.activeElement !== addressRef.current)
          setAddress(active.url);
      } else if (message.event === "closed") {
        // 닫힘은 서버가 SSE 를 끝내기를 기다리지 않고 바로 그린다.
        close(CLOSED[message.data.reason] ?? LOST);
      }
    };
    const run = async () => {
      let url = attempt === 0 ? startUrl : null;
      let retries = 0;
      let connected = false;
      while (!controller.signal.aborted) {
        try {
          const response = await openBrowserScreen(url, controller.signal);
          // 이미 한 번 붙은 뒤의 5xx 는 Control Plane 이 잠깐 닿지 않는 것이다. 다음 대기로 넘긴다.
          if (!response.ok && !(connected && response.status >= 500))
            return close(await describeFailure(response));
          if (!response.ok) throw new Error("screen unavailable");
          connected = true;
          generation.current += 1;
          open.current = true;
          url = null;
          onOpen();
          sentSize.current = "";
          resize();
          await readEventStream<ScreenEvent["data"]>(
            response,
            (data, event) => {
              retries = 0;
              onEvent({ by: "event-name", event, data } as ScreenEvent);
            },
          );
        } catch {
          // 연결이 깨졌다. 끊은 것이 이 화면이 아니면 아래에서 판단한다.
        }
        open.current = false;
        if (controller.signal.aborted) return;
        if (retries >= RECONNECT_MS.length) return close(LOST);
        // 말없이 끊겼다. 화면을 둔 채 기다렸다가 다시 연다.
        await wait(RECONNECT_MS[retries++]!);
      }
    };
    void run();
    return () => {
      open.current = false;
      controller.abort();
    };
  }, [
    attempt,
    startUrl,
    startTab,
    followAgent,
    onOpen,
    close,
    resize,
    send,
    addressRef,
    setAddress,
  ]);

  useEffect(() => {
    const area = areaRef.current;
    if (!area) return;
    let timer = 0;
    const observer = new ResizeObserver(() => {
      window.clearTimeout(timer);
      timer = window.setTimeout(resize, 300);
    });
    observer.observe(area);
    return () => {
      observer.disconnect();
      window.clearTimeout(timer);
    };
  }, [areaRef, resize]);

  const reopen = useCallback(() => {
    setClosed(null);
    setNotice(null);
    setFrame(null);
    setTabs([]);
    setDialog(null);
    setHold(NO_HOLD);
    setOwner(null);
    setAttempt((value) => value + 1);
  }, []);

  return {
    frame,
    tabs,
    closed,
    notice,
    setNotice,
    send,
    reopen,
    dialog,
    hold,
    setHold,
    owner,
    setOwner,
    ownerSeq,
  };
}
