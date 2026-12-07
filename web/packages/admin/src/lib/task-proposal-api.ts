import { playbookRequest } from "./playbook-api.ts";

export type TaskProposal = {
  id: number;
  revision: number;
  site: string;
  kind: "FIX" | "NEW_PLAYBOOK" | "BLOCKED";
  filePath: string | null;
  section: string;
  content: string;
  proposerCount: number;
  rejectedBefore: boolean;
  rejectedReason: string | null;
};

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
