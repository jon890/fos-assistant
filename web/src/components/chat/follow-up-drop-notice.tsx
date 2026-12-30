"use client";

import {
  createContext,
  useCallback,
  useContext,
  useEffect,
  useState,
  type ReactNode,
} from "react";
import { Notice } from "@/components/ui/notice";

const DropNotice = createContext<() => void>(() => undefined);

export function useRunningDropNotice() {
  return useContext(DropNotice);
}

/** 목록을 다시 읽어 카드가 사라져도 화면에 안내를 남긴다. 연달아 닫으면 마지막부터 다시 센다. */
export function FollowUpDropNoticeProvider({
  children,
}: {
  children: ReactNode;
}) {
  const [sequence, setSequence] = useState(0);
  const show = useCallback(() => setSequence((value) => value + 1), []);
  useEffect(() => {
    if (!sequence) return;
    const timer = window.setTimeout(() => setSequence(0), 5000);
    return () => window.clearTimeout(timer);
  }, [sequence]);

  return (
    <DropNotice.Provider value={show}>
      {children}
      {sequence > 0 ? (
        <Notice
          variant="warning"
          role="status"
          className="pointer-events-none fixed inset-x-4 top-(--menu-top) z-50 mx-auto max-w-md shadow-float"
        >
          이미 시작한 일은 계속돼요. 대화에서 진행을 볼 수 있어요.
        </Notice>
      ) : null}
    </DropNotice.Provider>
  );
}
