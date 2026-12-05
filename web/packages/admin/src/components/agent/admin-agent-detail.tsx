"use client";

import {
  AgentDetailBody,
  type AgentDetailProps,
} from "@fos/shared/components/agent/agent-detail-body.tsx";
import type { AdminAgent } from "@fos/shared/lib/agent.ts";
import { AgentAdminSection } from "./agent-admin-section.tsx";
import { AgentMemorySection } from "./agent-memory-section.tsx";

export function AdminAgentDetail({
  detail,
  agent,
}: {
  detail: AgentDetailProps;
  agent?: AdminAgent;
}) {
  return (
    <AgentDetailBody
      {...detail}
      renderExtraSections={(visibility) =>
        agent ? (
          <>
            <AgentMemorySection code={detail.code} />
            {visibility ? (
              <AgentAdminSection initialAgent={agent} visibility={visibility} />
            ) : null}
          </>
        ) : null
      }
    />
  );
}
