"use client";

import { useEffect, useRef, type ReactNode } from "react";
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
import { ScreenFrame } from "./screen-frame";
import { useScreenHold } from "./screen-hold-band";
import { StageView, type ScreenBarContext } from "./stage-view";
import { blocksInput, holdBand } from "@/lib/screen-hold";

/** 조합 중 Enter 와 조합이 끝난 뒤의 Enter 가 같은 누름이라고 보는 간격이다. */
const ENTER_DEDUP_MS = 100;

/**
 * 내 브라우저의 지금 화면을 그리고 누르기, 끌기, 글자를 보낸다. 입력 변환은 `docs/features/browser/user-browser/flow.md` 의 「로그인 화면」 이,
 * 껍데기와 얇은 줄은 `docs/features/browser/handoff-screen/README.md` 의 「정한 규칙」 이 갖는다. 도구 줄, 주소 칸, 「전체 화면」 은 없다.
 * 입력 내용은 로그에 남기지 않는다.
 */
export function BrowserScreen({
  handoffId = null,
  onOpen,
  onScreen,
  onReopen,
  conversationId = null,
  onGivenBack,
  fill = false,
  bar,
}: {
  /** 화면을 넘긴 카드의 번호다. 답 안의 화면 크게 보기처럼 카드 없이 열면 없다 */
  handoffId?: string | null;
  onOpen: () => void;
  /** 받은 지금 화면을 밖에 알린다. 넘기기 카드 자리 화면이 넘긴 화면의 주소를 본다. */
  onScreen?: (screen: ScreenView) => void;
  /** 있으면 「다시 열기」 가 안에서 다시 잇지 않고 이것을 부른다. 넘기기 카드 자리 화면이 화면을 새로 만든다. */
  onReopen?: () => void;
  /** 대화 안 화면이면 그 대화의 공개 번호다. 「직접 할게요」 가 실어 보내 그 대화의 넘기기 알림을 줄인다. */
  conversationId?: string | null;
  /** 「돌려주기」 가 성공한 뒤 부른다. 대화 화면이 열린 넘기기가 있으면 글을 보낸다. */
  onGivenBack?: () => void;
  /** 부모 flex 열의 남는 높이를 원격 화면 칸이 채운다. 좁은 폭의 넘기기 전체 화면이 쓴다. */
  fill?: boolean;
  /** 그림 칸 아래 얇은 줄이다(`docs/features/browser/handoff-screen/design.md` 의 「무대 모드」). */
  bar: (ctx: ScreenBarContext) => ReactNode;
}) {
  const areaRef = useRef<HTMLDivElement>(null);
  const imgRef = useRef<HTMLImageElement>(null);
  const keysRef = useRef<HTMLInputElement>(null);
  const stream = useScreenStream({ handoffId, onOpen, onScreen, areaRef });
  const { frame, closed, notice, setNotice, send, reopen, dialog } = stream;
  // 사람이 쥐지 않으면 보기 전용이다(browser-lock 스펙 REQ1). 서버도 입력을 버리므로 여기서 막는 것은 보이는 모양이다.
  const band = closed === null ? holdBand(stream.owner) : null;
  const viewOnly = blocksInput(band);
  const inputOff = closed !== null || viewOnly;
  const holds = useScreenHold({
    setOwner: stream.setOwner,
    ownerSeq: stream.ownerSeq,
    band,
    conversationId,
    onGivenBack,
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
          <ScreenKeyboard keysRef={keysRef} send={send} off={inputOff} />
        </ScreenFrame>
      }
      ctx={{
        band,
        holds,
        inputOff,
        focusKeys: () => keysRef.current?.focus(),
        send,
        currentSite: stream.screen?.site,
      }}
    />
  );
}

/** 글자 조합과 키 입력은 프레임 크기와 독립적으로 유지한다. */
function ScreenKeyboard({
  keysRef,
  send,
  off,
}: {
  keysRef: React.RefObject<HTMLInputElement | null>;
  send: (input: ScreenInput) => void;
  /** 화면이 닫혔거나 보기 전용이면 키를 보내지 않는다. */
  off: boolean;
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
    // Escape 는 원격 페이지로 보내지 않는다. 화면을 접는 Esc 다(handoff-screen 스펙 DECISION37).
    if (event.key === "Escape") return;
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
