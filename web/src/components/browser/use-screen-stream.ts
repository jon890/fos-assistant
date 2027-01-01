"use client";

import {
  useCallback,
  useEffect,
  useRef,
  useState,
  type RefObject,
} from "react";
import { describeError, describeFailure } from "@/components/error-message";
import { openBrowserScreen, sendScreenInput } from "@/lib/browser-api";
import type { ScreenOwner } from "@/lib/screen-hold";
import { readEventStream } from "@/lib/stream";
import type { SseEvents } from "@/lib/contracts/generated/sse-events";
import { resizeFor, type ScreenInput } from "@/components/browser/screen-input";

type ScreenEvent = SseEvents["GET /api/v1/browser/screen"];
type ScreenEventData<Name extends ScreenEvent["event"]> = Extract<
  ScreenEvent,
  { event: Name }
>["data"];

export type Frame = ScreenEventData<"frame">;
/** 지금 화면의 제목과 주소, 딸린 창인지다. 뜻은 `docs/features/browser/browser-single-screen/design.md` 의 「원격 화면」 이 갖는다. */
export type ScreenView = ScreenEventData<"screen">;
/** 지금 브라우저를 쓰는 일의 이름과 대화다. */
export type ScreenWork = ScreenEventData<"owner">["work"];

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
/**
 * 붙어 있던 화면이 지금 사라진 카드의 번호다. 카드가 대화 안에서 자리를 옮기면 화면이 같은 그리기에서 사라졌다 다시 생긴다. 그때 다시 여는 것은
 * 사람이 연 것이 아니므로 서버에 `reconnect` 로 알린다. 그리기가 끝나면 비운다. 사람이 접었다 다시 펼치면 새로 연 것이다.
 */
const moving = new Set<string>();

const LOST = "화면 연결이 끊겼어요. 다시 열어 주세요.";

/** 다시 열기를 다 쓴 마지막 응답에서 확인한 브라우저 오류만 보인다. 연결 단절이나 서버 내부 오류를 브라우저가 꺼진 것으로 보지 않는다. */
async function finalReconnectFailure(response: Response): Promise<string> {
  try {
    const { code } = (await response.json()) as { code?: unknown };
    if (code === "BROWSER_START_FAILED" || code === "BROWSER_UNAVAILABLE")
      return describeError(code, LOST);
  } catch {
    // 오류 본문을 읽지 못해도 연결이 끊겼다는 사실은 남는다.
  }
  return LOST;
}

/**
 * 카드가 넘긴 화면 SSE 의 수명과 입력 전송이다. 동작은 `docs/features/browser/user-browser/flow.md` 의 「로그인 화면」 이 갖는다.
 * 그 카드의 일이 쓰는 브라우저의 지금 화면을 연다. 다시 열 때도 지금 화면을 그대로 본다. 탭을 고르지 않는다. 서버가 지금 화면을 따라가고 `screen` 사건으로 알린다.
 */
export function useScreenStream({
  handoffId,
  onScreen,
  areaRef,
}: {
  /** 화면을 넘긴 카드의 번호다. 화면 열기와 입력이 같은 번호를 보낸다 */
  handoffId: string;
  /** SSE 의 `screen` 사건을 받을 때마다 알린다. 넘기기 카드 자리 화면이 넘긴 화면의 주소를 본다. */
  onScreen?: (screen: ScreenView) => void;
  areaRef: RefObject<HTMLDivElement | null>;
}) {
  const [attempt, setAttempt] = useState(0);
  const [frame, setFrame] = useState<Frame | null>(null);
  const [screen, setScreen] = useState<ScreenView | null>(null);
  const [closed, setClosed] = useState<string | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const [dialog, setDialog] = useState<ScreenDialogView | null>(null);
  const [owner, setOwner] = useState<ScreenOwner | null>(null);
  const [work, setWork] = useState<ScreenWork>(null);
  const [passed, setPassed] = useState(false);
  /** 서버가 브라우저를 켜고 화면을 열었는가. 첫 그림을 기다리는 시간은 이때부터 센다. */
  const [connected, setConnected] = useState(false);
  /** 열린 연결이 있을 때만 참이다. 끊긴 동안의 입력은 버린다. */
  const open = useRef(false);
  /** 연결마다 하나씩 늘린다. 앞 연결에 보낸 입력의 오류는 화면을 닫지 않는다. */
  const generation = useRef(0);
  const stream = useRef<AbortController | null>(null);
  const queue = useRef<Promise<void>>(Promise.resolve());
  const sentSize = useRef("");
  // 렌더마다 바뀌는 함수를 연결 effect 의 의존 목록에 넣지 않으려고 ref 로 읽는다.
  const onScreenRef = useRef(onScreen);
  useEffect(() => {
    onScreenRef.current = onScreen;
  }, [onScreen]);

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
          const response = await sendScreenInput(handoffId, input);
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
    [close, handoffId],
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
    const onEvent = (message: ScreenEvent) => {
      if (message.event === "frame") setFrame(message.data);
      else if (message.event === "card") setPassed(message.data.passed);
      else if (message.event === "owner") {
        setOwner(message.data.owner);
        setWork(message.data.work);
      } else if (message.event === "dialog") {
        setDialog(
          message.data.open
            ? {
                type: message.data.type ?? "alert",
                message: message.data.message ?? "",
              }
            : null,
        );
      } else if (message.event === "screen") {
        const next = message.data;
        setScreen(next);
        onScreenRef.current?.(next);
      } else if (message.event === "closed") {
        // 닫힘은 서버가 SSE 를 끝내기를 기다리지 않고 바로 그린다.
        close(CLOSED[message.data.reason] ?? LOST);
      }
    };
    let attached = moving.delete(handoffId);
    const run = async () => {
      let retries = 0;
      while (!controller.signal.aborted) {
        try {
          const response = await openBrowserScreen(
            handoffId,
            controller.signal,
            attached,
          );
          // 이미 한 번 붙은 뒤의 5xx 는 Control Plane 이 잠깐 닿지 않는 것이다. 다음 대기로 넘긴다.
          if (!response.ok && !(attached && response.status >= 500))
            return close(await describeFailure(response));
          if (!response.ok) {
            if (retries < RECONNECT_MS.length)
              throw new Error("screen unavailable");
            const message = await finalReconnectFailure(response);
            if (controller.signal.aborted) return;
            return close(message);
          }
          attached = true;
          setConnected(true);
          generation.current += 1;
          open.current = true;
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
        setConnected(false);
        if (retries >= RECONNECT_MS.length) return close(LOST);
        // 말없이 끊겼다. 화면을 둔 채 기다렸다가 다시 연다.
        await wait(RECONNECT_MS[retries++]!);
      }
    };
    void run();
    return () => {
      open.current = false;
      // 스스로 닫힌 화면은 이미 끊겨 있다. 「다시 열기」 는 사람이 연 것이다
      if (attached && !controller.signal.aborted) {
        moving.add(handoffId);
        window.setTimeout(() => moving.delete(handoffId), 0);
      }
      controller.abort();
    };
  }, [attempt, close, handoffId, resize, send]);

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

  /** 사람이 다시 열기 전에 지금 연결을 끊는다. 끊지 않으면 자리를 옮긴 화면으로 보아 사람이 연 것으로 세지 않는다. */
  const drop = useCallback(() => {
    open.current = false;
    stream.current?.abort();
  }, []);

  const reopen = useCallback(() => {
    setConnected(false);
    setClosed(null);
    setNotice(null);
    setFrame(null);
    setScreen(null);
    setDialog(null);
    setOwner(null);
    setWork(null);
    setAttempt((value) => value + 1);
  }, []);

  return {
    frame,
    connected,
    screen,
    closed,
    notice,
    setNotice,
    send,
    drop,
    reopen,
    dialog,
    owner,
    work,
    passed,
  };
}
