"use client";

import {
  AgentDetailBody,
  type AgentDetailProps,
} from "@fos/shared/components/agent/agent-detail-body.tsx";
import type { AdminAgent } from "@fos/shared/lib/agent.ts";
import { AgentAdminSection } from "./agent-admin-section.tsx";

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
      extraSections={agent ? <AgentAdminSection initialAgent={agent} /> : null}
    />
  );
}
