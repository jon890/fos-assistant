import type { components } from "@fos/shared/contracts/control-plane";
import { playbookRequest } from "./playbook-api.ts";

export type TaskProposal = components["schemas"]["TaskKnowledgeProposal"];

const ROOT = "/api/admin/task-knowledge/proposals";

export function readTaskProposals(signal: AbortSignal) {
  return playbookRequest<TaskProposal[]>(
    ROOT,
    "공용 제안을 불러오지 못했어요.",
    { signal },
  );
}

export function decideTaskProposal(
  proposal: TaskProposal,
  change:
    | { reason: string }
    | { path: string; expectedRevision: number; content: string }
    | { files: Record<string, string> }
    | null,
) {
  const action = change && "reason" in change ? "reject" : "accept";
  return playbookRequest<null>(
    `${ROOT}/${proposal.id}/${action}`,
    "공용 제안을 처리하지 못했어요.",
    {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({
        expectedProposalRevision: proposal.revision,
        ...change,
      }),
    },
  );
}
