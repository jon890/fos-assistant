"use client";

import {
  createContext,
  useContext,
  useEffect,
  useLayoutEffect,
  type Dispatch,
  type ReactNode,
  type SetStateAction,
} from "react";
import { createPortal } from "react-dom";
import { STILL_FACE, type FaceLook } from "@/lib/jelly-mood";

/**
 * 위 막대와 머리 줄 가운데 비서 묶음을 보일지다(docs/features/chat/assistant-presence/design.md 의 「묶음을 보일지(PR1)」).
 * `pending` 은 이력을 다 읽기 전이라 가운데를 비우고 높이만 잡는다. `shown` 은 묶음을 보인다. `start` 는 새 대화 화면이라
 * 가운데를 비우고 지금 높이로 돌아간다.
 */
export type ShellPresence = "pending" | "shown" | "start";

/** 대화 화면이 화면 틀에 알리는 지금 대화의 목적이다. 대화 화면이 아니거나 아직 모르면 null 이다 */
export type ChatPurpose = "CHAT" | "CHECK" | "ROOM" | null;

type ChatChrome = {
  setPurpose: Dispatch<SetStateAction<ChatPurpose>>;
  /** 위 막대 비서 얼굴의 모습이다. 기본 대화가 알린다(agent-avatar 설계 DECISION6) */
  setFace?: Dispatch<SetStateAction<FaceLook>>;
  /** 위 막대 가운데 묶음을 보일지다. 대화 화면이 알린다 */
  setPresence?: Dispatch<SetStateAction<ShellPresence>>;
  /** 휴대폰 위 막대의 이름 아래 한 줄 자리와 오른쪽 끝 자리다. 위 막대가 없는 틀이면 null 이다 */
  slots: {
    subtitle: HTMLElement | null;
    actions: HTMLElement | null;
  };
};

const ChatChromeContext = createContext<ChatChrome | null>(null);

export const ChatChromeProvider = ChatChromeContext.Provider;

/**
 * 지금 대화의 목적을 화면 틀에 알린다. 틀은 보관함 대화(기본 대화가 아닌 대화)를 「설정」 곳으로 보고 위 막대에 뒤로 가기를 둔다
 * (single-chat-ui design 「화면 틀(PR1)」).
 */
export function useShellChatPurpose(purpose: ChatPurpose): void {
  const chrome = useContext(ChatChromeContext);
  const setPurpose = chrome?.setPurpose;
  useEffect(() => {
    setPurpose?.(purpose);
    return () => setPurpose?.(null);
  }, [setPurpose, purpose]);
}

/**
 * 위 막대 비서 얼굴의 모습을 화면 틀에 알린다(docs/features/chat/agent-avatar/spec.md 의 REQ6). null 이면 알리지 않는다.
 * 화면이 사라지면 멈춘 기본 모습으로 되돌린다.
 */
export function useShellFace(look: FaceLook | null): void {
  const setFace = useContext(ChatChromeContext)?.setFace;
  const mood = look?.mood ?? null;
  const motion = look?.motion ?? null;
  useEffect(() => {
    if (!setFace || mood === null || motion === null) return;
    setFace({ mood, motion });
    return () => setFace(STILL_FACE);
  }, [setFace, mood, motion]);
}

/**
 * 위 막대와 머리 줄 가운데 묶음을 보일지 화면 틀에 알린다. 그림이 그려지기 전에 알려 위 막대가 같은 그림에서 따른다.
 * 화면이 사라지면 `pending` 으로 되돌려 다음 대화 화면이 앞 화면의 값을 물려받지 않는다.
 */
export function useShellPresence(presence: ShellPresence): void {
  const setPresence = useContext(ChatChromeContext)?.setPresence;
  useLayoutEffect(() => {
    setPresence?.(presence);
  }, [setPresence, presence]);
  useLayoutEffect(() => () => setPresence?.("pending"), [setPresence]);
}

/** 휴대폰 위 막대의 자리에 그린다. 넓은 화면에서는 위 막대가 CSS 로 숨으므로 함께 숨는다. */
export function TopBarSlot({
  slot,
  children,
}: {
  slot: "subtitle" | "actions";
  children: ReactNode;
}) {
  const target = useContext(ChatChromeContext)?.slots[slot] ?? null;
  return target ? createPortal(children, target) : null;
}
