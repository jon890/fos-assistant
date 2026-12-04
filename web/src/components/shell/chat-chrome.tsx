"use client";

import { createContext, useContext, type ReactNode } from "react";
import { createPortal } from "react-dom";

type ChatChrome = {
  /** 휴대폰 위 막대의 이름 아래 자리와 오른쪽 끝 자리, 앱 이름 대신 보일 상태 줄 자리다. 위 막대가 없는 틀이면 null 이다 */
  slots: {
    subtitle: HTMLElement | null;
    actions: HTMLElement | null;
    status?: HTMLElement | null;
  };
};

const ChatChromeContext = createContext<ChatChrome | null>(null);

export const ChatChromeProvider = ChatChromeContext.Provider;

/** 휴대폰 위 막대의 자리에 그린다. 넓은 화면에서는 위 막대가 CSS 로 숨으므로 함께 숨는다. */
export function TopBarSlot({
  slot,
  children,
}: {
  slot: "subtitle" | "actions" | "status";
  children: ReactNode;
}) {
  const target = useContext(ChatChromeContext)?.slots[slot] ?? null;
  return target ? createPortal(children, target) : null;
}
