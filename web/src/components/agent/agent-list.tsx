import Link from "next/link";
import { AgentAvatar } from "@/components/agent/agent-avatar";
import { Card } from "@/components/ui/card";
import { EmptyState } from "@/components/ui/empty-state";
import { CONNECTOR_REMOVED_NOTICE, type AgentView } from "@/lib/agent";
import { capabilitiesLine } from "@/lib/agent-badge";

/** 쓸 수 있는 에이전트의 목록이다. 에이전트 화면과 연결 화면의 「함께 일하는 비서」 묶음이 같은 것을 그린다. */
export function AgentList({ agents }: { agents: readonly AgentView[] }) {
  return agents.length === 0 ? (
    <EmptyState
      title="아직 에이전트가 없어요"
      description="새 에이전트를 만들어 보세요"
    />
  ) : (
    // 열을 정하지 않은 grid 는 칸이 줄바꿈하지 않는 글자 길이만큼 넓어져 휴대폰에서 틀을 넘는다. 한 열(minmax(0, 1fr))로 묶는다.
    <ul aria-label="쓸 수 있는 에이전트" className="grid grid-cols-1 gap-3">
      {agents.map((agent) => (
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
                <span className="block text-base font-medium break-words">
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
  );
}
