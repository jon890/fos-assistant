"use client";

import {
  createContext,
  useContext,
  useEffect,
  useLayoutEffect,
  useSyncExternalStore,
  type Dispatch,
  type ReactNode,
  type SetStateAction,
} from "react";
import { createPortal } from "react-dom";
import { STILL_FACE, type FaceLook } from "@/lib/avatar-look";

/**
 * 위 막대와 머리 줄 가운데 비서 묶음을 보일지다(docs/features/chat/assistant-presence/design.md 의 「묶음을 보일지(PR1)」).
 * `pending` 은 이력을 다 읽기 전이라 가운데를 비운다. `shown` 은 묶음을 보인다. `start` 는 새 대화 화면이라 가운데를 비운다.
 * 묶음은 대화 위에 떠서 어느 값에서나 대화 자리는 같다.
 */
export type ShellPresence = "pending" | "shown" | "start";

/**
 * 위쪽 배치와 누르는 동작이다(docs/features/chat/assistant-presence/design.md 의 「떠 있는 비서(PR1, 위 막대 없애기로 고침)」).
 * `floating` 은 기본 대화이거나 아직 목적을 모르는 동안이라, 위 막대를 없애 대화를 화면 맨 위까지 올리고 비서 묶음을
 * 그 위에 띄운다. 거짓이면 예전처럼 제목 막대가 대화를 밀어낸다. `onOpen` 은 얼굴과 이름을 누르면 여는 할 일 화면이다.
 */
export type PresenceFloat = { floating: boolean; onOpen: (() => void) | null };

/** 대화 화면이 알리기 전의 값이다. 대화 경로는 기본 대화로 열리므로 띄운 배치로 시작해 열린 뒤 대화가 밀리지 않는다 */
export const IDLE_FLOAT: PresenceFloat = { floating: true, onOpen: null };

/** 화면 틀이 그린 자리 요소를 담는다. 요소가 바뀌면 구독한 곳만 다시 그린다 */
export type ShellSlot = {
  set(node: HTMLElement | null): void;
  get(): HTMLElement | null;
  subscribe(onChange: () => void): () => void;
};

/**
 * 자리 요소를 context 값이 아니라 여기에 담는 까닭이 있다. 요소는 화면 틀이 붙은 직후에 정해지는데, 그때 context 값이 바뀌면
 * React 는 아직 받는 중인 본문(`loading.tsx` 가 있는 경로)의 서버 HTML 을 버리고 새로 그린다. 그러면 다른 화면의 뼈대가 잠깐
 * 보이고 이미 보이던 링크가 새 요소로 바뀌어 누르기가 사라진다.
 */
export function createShellSlot(): ShellSlot {
  let current: HTMLElement | null = null;
  const listeners = new Set<() => void>();
  return {
    set(node) {
      if (node === current) return;
      current = node;
      for (const listener of listeners) listener();
    },
    get: () => current,
    subscribe(onChange) {
      listeners.add(onChange);
      return () => listeners.delete(onChange);
    },
  };
}

const noSubscription = () => () => {};
const noSlot = () => null;

type ChatChrome = {
  /** 위 막대 비서 얼굴의 모습이다. 기본 대화가 알린다(agent-avatar 설계 DECISION6) */
  setFace?: Dispatch<SetStateAction<FaceLook>>;
  /** 위 막대 가운데 묶음을 보일지다. 대화 화면이 알린다 */
  setPresence?: Dispatch<SetStateAction<ShellPresence>>;
  /** 위쪽 배치와 누르는 동작이다. 대화 화면이 알린다 */
  setFloat?: Dispatch<SetStateAction<PresenceFloat>>;
  /** 휴대폰 위 막대의 이름 아래 한 줄 자리다. 위 막대가 없는 틀이면 담긴 요소가 null 이다 */
  slots: {
    subtitle: ShellSlot;
  };
};

const ChatChromeContext = createContext<ChatChrome | null>(null);

export const ChatChromeProvider = ChatChromeContext.Provider;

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
export function useShellPresence(
  presence: ShellPresence,
  float: PresenceFloat,
): void {
  const chrome = useContext(ChatChromeContext);
  const setPresence = chrome?.setPresence;
  const setFloat = chrome?.setFloat;
  const { floating, onOpen } = float;
  useLayoutEffect(() => {
    setPresence?.(presence);
  }, [setPresence, presence]);
  useLayoutEffect(() => () => setPresence?.("pending"), [setPresence]);
  useLayoutEffect(() => {
    setFloat?.({ floating, onOpen });
  }, [setFloat, floating, onOpen]);
  useLayoutEffect(() => () => setFloat?.(IDLE_FLOAT), [setFloat]);
}

/** 휴대폰 위 막대의 자리에 그린다. 넓은 화면에서는 위 막대가 CSS 로 숨으므로 함께 숨는다. */
export function TopBarSlot({
  slot,
  children,
}: {
  slot: "subtitle";
  children: ReactNode;
}) {
  const store = useContext(ChatChromeContext)?.slots[slot];
  const target = useSyncExternalStore(
    store?.subscribe ?? noSubscription,
    store?.get ?? noSlot,
    noSlot,
  );
  return target ? createPortal(children, target) : null;
}
