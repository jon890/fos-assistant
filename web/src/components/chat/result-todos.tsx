"use client";

import { createContext, useContext, type ReactNode } from "react";
import { roomResultOf } from "@/lib/room";

type TodosFor = (executionId: number | null | undefined) => ReactNode[];

const ResultTodosContext = createContext<TodosFor>(() => []);

/**
 * 결과 메시지 아래에 그릴 할 일 카드를 결과 메시지 컴포넌트에 넘긴다(check-result-message 설계 「할 일 제안 카드(PR1)」). 메시지 목록의 속성을
 * 늘리지 않으려고 context 로 넘긴다.
 */
export function ResultTodosProvider({
  value,
  children,
}: {
  value: TodosFor;
  children: ReactNode;
}) {
  return (
    <ResultTodosContext.Provider value={value}>
      {children}
    </ResultTodosContext.Provider>
  );
}

/** 그 결과 메시지의 루트 실행 번호로 낸 할 일 카드다 */
export function useResultTodos(): TodosFor {
  return useContext(ResultTodosContext);
}

/**
 * 할 일 카드에만 쓰는 번호 묶음이다. 보이는 답의 실행 번호에 보이는 결과 메시지의 루트 실행 번호를 더한다. 맡긴 일, 승인, 넘기기, 상품 카드의
 * 자리를 정하는 묶음(`shownAnswers`)에는 더하지 않는다. 더하면 그 카드들이 결과 메시지 아래로 옮겨 올 수 있다.
 */
export function withResultRoots(
  shown: ReadonlySet<number>,
  visible: readonly { turn: { role: string; content: string } }[],
): ReadonlySet<number> {
  const roots = visible.flatMap(({ turn }) => {
    if (turn.role !== "SYSTEM") return [];
    const result = roomResultOf(turn.content);
    return result !== null &&
      !("unreadable" in result) &&
      result.rootExecutionId !== null
      ? [result.rootExecutionId]
      : [];
  });
  return roots.length === 0 ? shown : new Set([...shown, ...roots]);
}
