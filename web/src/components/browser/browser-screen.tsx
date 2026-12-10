"use client";

import {
  useEffect,
  useRef,
  useState,
  type ComponentProps,
  type ReactNode,
} from "react";
import { Button } from "@/components/ui/button";
import { Notice } from "@/components/ui/notice";
import { BrowserScreenToolbar } from "@/components/browser/browser-screen-toolbar";
import {
  screenKey,
  textInputs,
  type ScreenInput,
} from "@/components/browser/screen-input";
import { useScreenPointer } from "@/components/browser/use-screen-pointer";
import {
  useScreenStream,
  type ScreenView,
} from "@/components/browser/use-screen-stream";
import { useScreenFullscreen } from "./use-screen-fullscreen";
import { ScreenScrollControls } from "./screen-scroll-controls";
import { cn } from "cn";
import { ScreenFrame } from "./screen-frame";
import { ScreenDialog } from "./screen-dialog";
import { ScreenHoldBand, useScreenHold } from "./screen-hold-band";
import {
  asksTakeOver,
  blocksInput,
  holdBand,
  type HoldBand,
} from "@/lib/screen-hold";

/**
 * 무대 모드의 얇은 줄이 쓰는 화면 상태다. 동작은 `docs/features/browser/handoff-screen/design.md` 의 「무대 모드」 가 갖는다.
 */
export type ScreenBarContext = {
  /** 지금 잠금 상태다. 끊겼으면 null 이다 */
  band: HoldBand | null;
  /** 「직접 할게요」, 「돌려주기」, 확인 줄이다 */
  holds: ReturnType<typeof useScreenHold>;
  /** 끊겼거나 보기 전용이면 참이다 */
  inputOff: boolean;
  /** 숨은 글자 칸에 초점을 둔다. 사용자 누름 안에서 불러야 휴대폰 키보드가 뜬다 */
  focusKeys(): void;
  send(input: ScreenInput): void;
};

/** 조합 중 Enter 와 조합이 끝난 뒤의 Enter 가 같은 누름이라고 보는 간격이다. */
const ENTER_DEDUP_MS = 100;

/**
 * 내 브라우저의 지금 화면을 그리고 누르기, 끌기, 글자를 보낸다. 동작은 `docs/features/browser/user-browser/flow.md` 의 「로그인 화면」 이 갖는다.
 * 입력 내용은 로그에 남기지 않는다.
 */
export function BrowserScreen({
  startUrl,
  onOpen,
  onClose,
  onScreen,
  onReopen,
  conversationId = null,
  onGivenBack,
  fill = false,
  bar,
}: {
  startUrl: string | null;
  onOpen: () => void;
  onClose: () => void;
  /** 받은 지금 화면을 밖에 알린다. 넘기기 카드 자리 화면이 넘긴 화면의 주소를 본다. */
  onScreen?: (screen: ScreenView) => void;
  /** 있으면 「다시 열기」 가 안에서 다시 잇지 않고 이것을 부른다. 넘기기 카드 자리 화면이 화면을 새로 만든다. */
  onReopen?: () => void;
  /** 대화 안 화면이면 그 대화의 공개 번호다. 「직접 할게요」 가 실어 보내 그 대화의 넘기기 알림을 줄인다. */
  conversationId?: string | null;
  /** 「돌려주기」 가 성공한 뒤 부른다. 대화 화면이 열린 넘기기가 있으면 글을 보낸다. `/browser` 는 넘기지 않는다. */
  onGivenBack?: () => void;
  /** 부모 flex 열의 남는 높이를 원격 화면 칸이 채운다. 좁은 폭의 넘기기 전체 화면이 쓴다. */
  fill?: boolean;
  /**
   * 있으면 무대 모드다. 도구 줄, 「전체 화면」, 스크롤 단추, 위 띠, Esc 로 묻기를 그리지 않고 그림 칸 아래에 이것이 그린 얇은 줄을 둔다.
   * 넘겨받은 화면과 보기 화면이 쓴다(`docs/features/browser/handoff-screen/design.md` 의 「무대 모드」).
   */
  bar?: (ctx: ScreenBarContext) => ReactNode;
}) {
  const [address, setAddress] = useState(startUrl ?? "");
  const areaRef = useRef<HTMLDivElement>(null);
  const imgRef = useRef<HTMLImageElement>(null);
  const keysRef = useRef<HTMLInputElement>(null);
  const addressRef = useRef<HTMLInputElement>(null);
  const { screenRef, dialogRef, triggerRef, expanded, toggle, closeOverlay } =
    useScreenFullscreen();
  const stream = useScreenStream({
    startUrl,
    onOpen,
    onScreen,
    areaRef,
    addressRef,
    setAddress,
  });
  const { frame, screen, closed, notice, setNotice, send, reopen, dialog } =
    stream;
  // 사람이 쥐지 않으면 보기 전용이다(browser-lock 스펙 REQ1). 서버도 입력을 버리므로 여기서 막는 것은 보이는 모양이다.
  const band = closed === null ? holdBand(stream.owner, stream.hold) : null;
  const viewOnly = blocksInput(band);
  const inputOff = closed !== null || viewOnly;
  // 보기 전용이면 서버가 시작 주소로 가지 않는다(browser-lock 스펙 DECISION27). 「직접 할게요」 뒤에 그 주소를 연다
  // 처음 받은 owner 사건만 본다. 그때 사람이 쥐었으면 서버가 이미 그 주소로 갔다. 가져오기 도중 사람 차지가 된 것은 응답 뒤에 연다
  const startPending = useRef(startUrl);
  const firstOwner = useRef(true);
  useEffect(() => {
    if (stream.owner === null || !firstOwner.current) return;
    firstOwner.current = false;
    if (stream.owner.owner === "HUMAN") startPending.current = null;
  }, [stream.owner]);
  const holds = useScreenHold({
    setHold: stream.setHold,
    setOwner: stream.setOwner,
    ownerSeq: stream.ownerSeq,
    band,
    conversationId,
    onGivenBack,
    onTakenOver: () => {
      const url = startPending.current;
      startPending.current = null;
      if (url) send({ type: "navigate", url });
    },
    setNotice,
  });
  const pointer = useScreenPointer({
    areaRef,
    imgRef,
    keysRef,
    send,
    frameHeight: frame?.height ?? 0,
    viewOnlyPress: viewOnly ? holds.viewOnlyPress : undefined,
  });
  if (bar)
    return (
      <StageView
        bar={bar}
        closed={closed}
        notice={notice}
        dialog={dialog && !inputOff ? dialog : null}
        onReopen={onReopen ?? reopen}
        frame={
          <ScreenFrame
            areaRef={areaRef}
            imgRef={imgRef}
            fill={fill}
            frame={frame}
            closed={closed !== null}
            pointer={pointer}
          >
            <ScreenKeyboard
              keysRef={keysRef}
              send={send}
              off={inputOff}
              stage
            />
          </ScreenFrame>
        }
        ctx={{
          band,
          holds,
          inputOff,
          focusKeys: () => keysRef.current?.focus(),
          send,
        }}
      />
    );
  return (
    <dialog
      ref={dialogRef}
      open
      aria-label="내 브라우저 크게 보기"
      onKeyDown={(event) => {
        // Esc 도 화면 누르기처럼 묻기만 한다. 넘겨받으려면 띠의 「직접 할게요」 를 눌러야 한다
        if (event.key === "Escape" && asksTakeOver(holds.band)) holds.ask();
      }}
      onCancel={(event) => {
        event.preventDefault();
        closeOverlay();
      }}
      className={cn(
        "static m-0 max-h-none w-full max-w-none border-0 bg-background p-0 text-foreground",
        fill && "flex min-h-0 flex-1 flex-col",
        expanded && "fixed inset-0 h-dvh",
      )}
    >
      <section
        ref={screenRef}
        aria-label="로그인 화면"
        role={expanded ? "dialog" : undefined}
        aria-modal={expanded ? true : undefined}
        className={cn(
          "flex flex-col gap-3 bg-background",
          fill && "min-h-0 flex-1 gap-2",
          expanded && "fixed inset-0 z-50 h-dvh w-full overflow-y-auto p-3",
        )}
      >
        <Button
          ref={triggerRef}
          size="sm"
          variant="outline"
          className="self-end"
          onClick={() => void toggle()}
        >
          {expanded ? "전체 화면 닫기" : "전체 화면"}
        </Button>
        {closed ? (
          <Notice variant="info" role="status">
            <span>{closed}</span>
            <Button size="sm" className="ml-2" onClick={onReopen ?? reopen}>
              다시 열기
            </Button>
          </Notice>
        ) : null}
        <BrowserScreenToolbar
          address={address}
          onAddress={setAddress}
          addressRef={addressRef}
          title={screen?.title ?? null}
          disabled={closed !== null}
          viewOnly={viewOnly}
          send={send}
          onNotice={setNotice}
          onKeyboard={() => keysRef.current?.focus()}
          onClose={onClose}
        />
        {notice ? (
          <Notice variant="error" role="alert">
            {notice}
          </Notice>
        ) : null}
        <ScreenHoldBand {...holds} />
        {dialog && !inputOff ? (
          <ScreenDialog dialog={dialog} send={send} />
        ) : null}
        <div
          className={cn(
            "flex min-h-0 flex-col gap-2 md:flex-row",
            (expanded || fill) && "flex-1",
          )}
        >
          <ScreenFrame
            areaRef={areaRef}
            imgRef={imgRef}
            fill={expanded || fill}
            frame={frame}
            closed={closed !== null}
            pointer={pointer}
          >
            <ScreenKeyboard keysRef={keysRef} send={send} off={inputOff} />
          </ScreenFrame>
          <ScreenScrollControls
            send={send}
            height={frame?.height ?? 0}
            disabled={!frame || inputOff}
          />
        </div>
      </section>
    </dialog>
  );
}

/**
 * 무대 모드의 화면이다. 끊김 알림과 「다시 열기」, 오류, 사이트 확인 창, 그림 칸, 그 아래 진입점이 그린 얇은 줄만 둔다
 * (handoff-screen 스펙 REQ1, DECISION28).
 */
function StageView({
  bar,
  closed,
  notice,
  dialog,
  onReopen,
  frame,
  ctx,
}: {
  bar: (ctx: ScreenBarContext) => ReactNode;
  closed: string | null;
  notice: string | null;
  dialog: ComponentProps<typeof ScreenDialog>["dialog"] | null;
  onReopen: () => void;
  frame: ReactNode;
  ctx: ScreenBarContext;
}) {
  return (
    <section
      aria-label="내 브라우저 화면"
      className="flex min-h-0 flex-1 flex-col gap-2"
    >
      {closed ? (
        <Notice variant="info" role="status">
          <span>{closed}</span>
          <Button size="sm" className="ml-2" onClick={onReopen}>
            다시 열기
          </Button>
        </Notice>
      ) : null}
      {notice ? (
        <Notice variant="error" role="alert">
          {notice}
        </Notice>
      ) : null}
      {dialog ? <ScreenDialog dialog={dialog} send={ctx.send} /> : null}
      {frame}
      {bar(ctx)}
    </section>
  );
}

/** 글자 조합과 키 입력은 프레임 크기나 전체 화면 전환과 독립적으로 유지한다. */
function ScreenKeyboard({
  keysRef,
  send,
  off,
  stage = false,
}: {
  keysRef: React.RefObject<HTMLInputElement | null>;
  send: (input: ScreenInput) => void;
  /** 화면이 닫혔거나 보기 전용이면 키를 보내지 않는다. */
  off: boolean;
  /** 무대 모드면 Escape 를 원격 페이지로 보내지 않는다. 화면을 접는 Esc 다(handoff-screen 스펙 DECISION37). */
  stage?: boolean;
}) {
  const composing = useRef(false);
  const pendingEnter = useRef(false);
  const enterSentAt = useRef(-Infinity);
  // 휴대폰의 Backspace 는 keydown 에 키 이름이 오지 않아 beforeinput 으로 잡는다.
  useEffect(() => {
    const keys = keysRef.current;
    if (!keys || off) return;
    const onBeforeInput = (event: InputEvent) => {
      if (event.inputType !== "deleteContentBackward" || event.isComposing)
        return;
      if (keys.value) return;
      event.preventDefault();
      send({ type: "key", key: "Backspace" });
    };
    keys.addEventListener("beforeinput", onBeforeInput);
    return () => keys.removeEventListener("beforeinput", onBeforeInput);
  }, [off, send, keysRef]);

  // 조합을 마친 글자만 보내고 입력칸을 비운다. 조합 중인 한글은 조합이 끝난 뒤 보낸다.
  function flushText() {
    const keys = keysRef.current;
    if (composing.current || !keys?.value) return;
    if (off) {
      keys.value = "";
      return;
    }
    textInputs(keys.value).forEach(send);
    keys.value = "";
  }

  function sendEnter() {
    pendingEnter.current = false;
    enterSentAt.current = performance.now();
    send({ type: "key", key: "Enter" });
  }

  function keyDown(event: React.KeyboardEvent<HTMLInputElement>) {
    if (off) return;
    // 조합 중 Enter 는 조합한 글자 뒤에 한 번 보낸다.
    if (event.nativeEvent.isComposing) {
      if (event.key === "Enter") pendingEnter.current = true;
      return;
    }
    // Shift+Tab 은 화면 밖으로 초점을 옮기게 둔다.
    if (event.key === "Tab" && event.shiftKey) return;
    if (stage && event.key === "Escape") return;
    const input = screenKey(event.key);
    if (!input) return;
    event.preventDefault();
    flushText();
    if (event.key !== "Enter") return send(input);
    // 조합을 끝낸 Enter 가 한 번 더 오는 브라우저가 있어 겹친 것은 버린다.
    if (performance.now() - enterSentAt.current >= ENTER_DEDUP_MS) sendEnter();
  }

  // 조합이 끝난 자리에서 입력칸을 바로 비우면 입력기가 글자를 다시 넣는 브라우저가 있어 한 박자 미룬다.
  function compositionEnd() {
    composing.current = false;
    window.setTimeout(() => {
      flushText();
      if (pendingEnter.current) sendEnter();
    }, 0);
  }

  return (
    <input
      ref={keysRef}
      aria-label="화면에 글자 넣기"
      autoCapitalize="off"
      autoComplete="off"
      autoCorrect="off"
      spellCheck={false}
      className="absolute top-0 left-0 size-px text-base opacity-0"
      onKeyDown={keyDown}
      onInput={(event) => {
        if (!(event.nativeEvent as InputEvent).isComposing) flushText();
      }}
      onCompositionStart={() => {
        composing.current = true;
      }}
      onCompositionEnd={compositionEnd}
    />
  );
}
