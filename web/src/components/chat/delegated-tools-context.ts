"use client";

import { createContext, useContext } from "react";
import type { DelegatedTools } from "@/lib/avatar-look";

const EMPTY: DelegatedTools = new Map();

const DelegatedToolsContext = createContext<DelegatedTools>(EMPTY);

/**
 * 맡긴 실행 번호마다 지금 도는 도구 줄을 맡긴 일 카드에 알린다(docs/features/chat/agent-avatar/design.md 의 "맡긴 일 카드의 모습(PR3)").
 * 카드는 대화 목록 깊이 그려져 props 대신 context 로 둔다.
 */
export const DelegatedToolsProvider = DelegatedToolsContext.Provider;

export function useDelegatedTools(): DelegatedTools {
  return useContext(DelegatedToolsContext);
}
