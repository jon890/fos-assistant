"use client";

import {
  createContext,
  useCallback,
  useContext,
  useEffect,
  useMemo,
  useState,
  type ReactNode,
} from "react";
import { ATTENTION_CHANGED_EVENT, readFollowUps } from "@/lib/follow-up-api";

type TodoDot = {
  /** 「할 일」 화면의 챙기는 할 일이 하나라도 있다 */
  on: boolean;
  /** 이미 할 일 목록을 읽은 곳이 그 열린 할 일 수를 알린다. 따로 요청하지 않는다 */
  report: (openCount: number) => void;
};

const TodoDotContext = createContext<TodoDot>({ on: false, report: () => {} });

/**
 * 메인 내비게이션 「할 일」 곳의 점이다(todo-screen 스펙 REQ1, DECISION9, 설계 「메인 내비게이션과 점(PR1)」).
 *
 * <p>사용자의 열린 할 일이 하나라도 있으면 켠다. 처음 그릴 때와 할 일을 바꾼 웹 요청의 사건(`ATTENTION_CHANGED_EVENT`)에 읽고, 기본 대화와
 * 「할 일」 화면이 목록을 읽으면 그 수로 바꾼다. 읽지 못하면 앞 값을 둔다.
 */
export function TodoDotProvider({
  enabled,
  children,
}: {
  enabled: boolean;
  children: ReactNode;
}) {
  const [on, setOn] = useState(false);
  const [changes, setChanges] = useState(0);

  useEffect(() => {
    if (!enabled) return;
    const bump = () => setChanges((count) => count + 1);
    window.addEventListener(ATTENTION_CHANGED_EVENT, bump);
    return () => window.removeEventListener(ATTENTION_CHANGED_EVENT, bump);
  }, [enabled]);

  useEffect(() => {
    if (!enabled) return;
    let stale = false;
    void readFollowUps().then((result) => {
      if (stale || !result.ok) return;
      setOn((result.data ?? []).some((row) => row.status === "OPEN"));
    });
    return () => {
      stale = true;
    };
  }, [enabled, changes]);

  const report = useCallback((openCount: number) => setOn(openCount > 0), []);
  const value = useMemo(
    () => ({ on: enabled && on, report }),
    [enabled, on, report],
  );
  return (
    <TodoDotContext.Provider value={value}>{children}</TodoDotContext.Provider>
  );
}

/** 「할 일」 곳에 점을 붙일지다 */
export function useTodoDot(): boolean {
  return useContext(TodoDotContext).on;
}

/** 읽은 할 일 목록의 열린 수를 점에 알리는 함수다 */
export function useReportOpenFollowUps(): (openCount: number) => void {
  return useContext(TodoDotContext).report;
}
