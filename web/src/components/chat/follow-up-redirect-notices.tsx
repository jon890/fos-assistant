"use client";

import { createContext, useCallback, useContext, useState } from "react";

type UnsentDirections = {
  texts: Readonly<Partial<Record<string, string>>>;
  setText(id: string, text: string | null): void;
};

export const FollowUpRedirectNotices = createContext<UnsentDirections>({
  texts: {},
  setText: () => undefined,
});

/** 카드가 다른 열로 옮겨 가거나 제안이 챙기는 할 일이 되어도 보내지 못한 글은 그 화면에 남긴다. */
export function useFollowUpRedirectNotices(): UnsentDirections {
  const [texts, setTexts] = useState<UnsentDirections["texts"]>({});
  const setText = useCallback((id: string, text: string | null) => {
    setTexts((current) => {
      if ((current[id] ?? null) === text) return current;
      const next = { ...current };
      if (text === null) delete next[id];
      else next[id] = text;
      return next;
    });
  }, []);
  return { texts, setText };
}

export function useUnsentFollowUpDirection(id: string) {
  const { texts, setText } = useContext(FollowUpRedirectNotices);
  return {
    text: texts[id],
    setText: (text: string | null) => setText(id, text),
  };
}
