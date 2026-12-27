import { redirect } from "next/navigation";
import { auth } from "@/auth";
import { PageFrame } from "@/components/ui/page-frame";
import { LoadFailure } from "@/components/ui/page-state";
import { callContract } from "@/lib/control-plane";
import { AgentList } from "@/components/agent/agent-list";
import { CreateAgentDialog } from "@/components/agent/create-agent-dialog";
import { PAGE_HEADS } from "@/lib/page-head";

export default async function AgentsPage({
  searchParams,
}: {
  /** `new=1` 이면 「새 에이전트」 창을 열어 둔다. */
  searchParams: Promise<{ new?: string | string[] }>;
}) {
  const session = await auth();
  if (!session?.user?.email) redirect("/signin");

  const { new: openNew } = await searchParams;
  const result = await callContract("get", "/api/v1/agents");
  if (!result.ok)
    return (
      <PageFrame {...PAGE_HEADS.agents}>
        <LoadFailure message={result.message} />
      </PageFrame>
    );

  return (
    <PageFrame
      {...PAGE_HEADS.agents}
      action={<CreateAgentDialog defaultOpen={openNew === "1"} />}
    >
      <AgentList agents={result.data} />
    </PageFrame>
  );
}
