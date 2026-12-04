"use client";

import {
  createContext,
  useCallback,
  useContext,
  useEffect,
  useMemo,
  useRef,
  useState,
  type ReactNode,
} from "react";
import { ATTENTION_CHANGED_EVENT, readFollowUps } from "@/lib/follow-up-api";

type TodoDot = {
  /** 「할 일」 화면의 챙기는 할 일이 하나라도 있다 */
  on: boolean;
  /** 이미 할 일 목록을 읽은 곳이 그 열린 할 일 수를 알린다. 따로 요청하지 않는다 */
  report: (openCount: number) => void;
  /** 할 일 변경 사건에 목록을 스스로 다시 읽고 알리는 곳이 열려 있는 동안 잡는다. 돌려준 함수로 놓는다 */
  claim: () => () => void;
};

const TodoDotContext = createContext<TodoDot>({
  on: false,
  report: () => {},
  claim: () => () => {},
});

/**
 * 메인 내비게이션 「할 일」 곳의 점이다(todo-screen 스펙 REQ1, DECISION9, 설계 「메인 내비게이션과 점(PR1)」).
 *
 * <p>사용자의 열린 할 일이 하나라도 있으면 켠다. 처음 그릴 때와 할 일을 바꾼 웹 요청의 사건(`ATTENTION_CHANGED_EVENT`)에 읽고, 기본 대화와
 * 「할 일」 화면이 목록을 읽으면 그 수로 바꾼다. 읽지 못하면 앞 값을 둔다. 그 두 곳이 열려 있으면(`claim`) 변경 사건에 따로 읽지 않는다.
 * 같은 사건에 그 곳이 이미 목록을 다시 읽어 알리기 때문이다.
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
  const claims = useRef(0);
  // 알림을 받을 때마다 올린다. 그보다 먼저 보낸 조회의 응답은 더 낡은 목록이라 점에 쓰지 않는다.
  const generation = useRef(0);

  useEffect(() => {
    if (!enabled) return;
    const bump = () => {
      if (claims.current === 0) setChanges((count) => count + 1);
    };
    window.addEventListener(ATTENTION_CHANGED_EVENT, bump);
    return () => window.removeEventListener(ATTENTION_CHANGED_EVENT, bump);
  }, [enabled]);

  useEffect(() => {
    if (!enabled) return;
    let stale = false;
    const started = generation.current;
    void readFollowUps().then((result) => {
      if (stale || !result.ok || generation.current !== started) return;
      setOn((result.data ?? []).some((row) => row.status === "OPEN"));
    });
    return () => {
      stale = true;
    };
  }, [enabled, changes]);

  const report = useCallback((openCount: number) => {
    generation.current += 1;
    setOn(openCount > 0);
  }, []);
  const claim = useCallback(() => {
    claims.current += 1;
    return () => {
      claims.current -= 1;
    };
  }, []);
  const value = useMemo(
    () => ({ on: enabled && on, report, claim }),
    [enabled, on, report, claim],
  );
  return (
    <TodoDotContext.Provider value={value}>{children}</TodoDotContext.Provider>
  );
}

/** 「할 일」 곳에 점을 붙일지다 */
export function useTodoDot(): boolean {
  return useContext(TodoDotContext).on;
}

/**
 * 읽은 할 일 목록의 열린 수를 점에 알리는 함수다. `active` 인 동안은 이 곳이 변경 사건마다 목록을 다시 읽어 알린다고 보고 점이 따로 읽지
 * 않는다.
 */
export function useReportOpenFollowUps(
  active = true,
): (openCount: number) => void {
  const { report, claim } = useContext(TodoDotContext);
  useEffect(() => (active ? claim() : undefined), [active, claim]);
  return report;
}
