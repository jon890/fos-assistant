"use client";

import { createContext, useContext, useState, type ReactNode } from "react";

type UnsentDirections = {
  texts: Readonly<Record<string, string | null>>;
  setText(id: string, text: string | null): void;
};

const UnsentDirectionsContext = createContext<UnsentDirections | null>(null);

/** 보드의 할 일이 진행 중 열로 옮겨도 보내지 못한 글은 같은 할 일에 남긴다. */
export function FollowUpRedirectNoticesProvider({
  children,
}: {
  children: ReactNode;
}) {
  const [texts, setTexts] = useState<UnsentDirections["texts"]>({});
  return (
    <UnsentDirectionsContext.Provider
      value={{
        texts,
        setText: (id, text) =>
          setTexts((current) => ({ ...current, [id]: text })),
      }}
    >
      {children}
    </UnsentDirectionsContext.Provider>
  );
}

export function useUnsentFollowUpDirection(id: string) {
  const shared = useContext(UnsentDirectionsContext);
  const [local, setLocal] = useState<string | null>(null);
  return {
    text: shared ? (shared.texts[id] ?? null) : local,
    setText: (text: string | null) =>
      shared ? shared.setText(id, text) : setLocal(text),
  };
}
