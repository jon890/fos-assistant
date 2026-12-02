"use client";

import { useEffect, useState } from "react";
import { fetchAgentTools } from "@/lib/agent-api";
import type { AgentToolsView } from "@/lib/agent";

/**
 * 대화 에이전트가 문서를 읽을 수 있는지다. 켜진 도구에 셸이나 파일 도구(`SHELL_OR_FILE_TOOLSETS`)가 하나라도 있으면 참이다.
 * 실행 공간 밖 셸은 켤 수 없으므로 켜져 있으면 실행 공간이 있다(docs/features/connectors/career-evidence/design.md 의 「대화 문서 첨부」).
 *
 * <p>첨부를 받는 에이전트(요청자가 주인인 비공개 에이전트)만 묻는다. 아직 모르거나 읽지 못하면 null 이고, 화면은 그때 막지 않는다.
 */
export function useAgentReadsDocuments(
  agentCode: string,
  acceptsAttachments: boolean,
): boolean | null {
  const [state, setState] = useState<{ code: string; reads: boolean } | null>(
    null,
  );
  useEffect(() => {
    if (!acceptsAttachments || agentCode === "") return;
    let cancelled = false;
    fetchAgentTools(agentCode, false)
      .then((response) =>
        response.ok ? (response.json() as Promise<AgentToolsView>) : null,
      )
      .then((view) => {
        if (!cancelled && view)
          setState({ code: agentCode, reads: view.shellOrFileEnabled });
      })
      .catch(() => {
        // 도구를 읽지 못하면 모르는 채로 둔다. 서버가 올린 문서를 실행 입력에 적으므로 막지 않는다.
      });
    return () => {
      cancelled = true;
    };
  }, [agentCode, acceptsAttachments]);
  return state !== null && state.code === agentCode ? state.reads : null;
}
