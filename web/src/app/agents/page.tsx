import Link from "next/link";
import { redirect } from "next/navigation";
import { auth } from "@/auth";
import { Card } from "@/components/ui/card";
import { EmptyState } from "@/components/ui/empty-state";
import { PageFrame } from "@/components/ui/page-frame";
import { LoadFailure } from "@/components/ui/page-state";
import { callControlPlane } from "@/lib/control-plane";
import { CreateAgentDialog } from "@/components/agent/create-agent-dialog";
import { SpecialistAgentDialog } from "@/components/agent/specialist-agent-dialog";
import { CONNECTOR_REMOVED_NOTICE, type AgentView } from "@/lib/agent";
import { capabilitiesLine } from "@/lib/agent-badge";
import { PAGE_HEADS } from "@/lib/page-head";
import { AgentAvatar } from "@/components/agent/agent-avatar";

export default async function AgentsPage({
  searchParams,
}: {
  /** `new=1` 이면 「새 에이전트」 창을 열어 둔다. */
  searchParams: Promise<{ new?: string | string[] }>;
}) {
  const session = await auth();
  if (!session?.user?.email) redirect("/signin");

  const { new: openNew } = await searchParams;
  const result = await callControlPlane<AgentView[]>("/api/v1/agents");
  if (!result.ok)
    return (
      <PageFrame {...PAGE_HEADS.agents}>
        <LoadFailure message={result.message} />
      </PageFrame>
    );

  return (
    <PageFrame
      {...PAGE_HEADS.agents}
      action={
        <>
          <SpecialistAgentDialog />
          <CreateAgentDialog defaultOpen={openNew === "1"} />
        </>
      }
    >
      {result.data.length === 0 ? (
        <EmptyState
          title="아직 에이전트가 없어요"
          description="새 에이전트를 만들어 보세요"
        />
      ) : (
        // 열을 정하지 않은 grid 는 칸이 줄바꿈하지 않는 글자 길이만큼 넓어져 휴대폰에서 틀을 넘는다. 한 열(minmax(0, 1fr))로 묶는다.
        <ul aria-label="쓸 수 있는 에이전트" className="grid grid-cols-1 gap-3">
          {result.data.map((agent) => (
            <li key={agent.code} className="min-w-0">
              <Link
                prefetch={false}
                href={`/agents/${agent.code}`}
                className="block rounded-lg"
              >
                <Card className="flex-row items-center gap-3 px-4 hover:bg-accent">
                  <AgentAvatar
                    agent={agent}
                    primary={agent.primary === true}
                    mood="idle"
                    motion="still"
                    className="size-8"
                  />
                  <span className="min-w-0">
                    <span className="block truncate text-base font-medium">
                      {agent.name}
                    </span>
                    {agent.description ? (
                      <span className="block truncate text-sm text-muted-foreground">
                        {agent.description}
                      </span>
                    ) : null}
                    {capabilitiesLine(agent.capabilities) ? (
                      <span className="block truncate text-xs text-muted-foreground">
                        {capabilitiesLine(agent.capabilities)}
                      </span>
                    ) : null}
                    {/* 지우기는 사람이 한다. 상세로 들어가 지울 수 있게 목록에 남기고 까닭만 보인다. */}
                    {agent.connectorRemoved ? (
                      <span className="block truncate text-xs text-warning">
                        {CONNECTOR_REMOVED_NOTICE}
                      </span>
                    ) : null}
                  </span>
                </Card>
              </Link>
            </li>
          ))}
        </ul>
      )}
    </PageFrame>
  );
}
