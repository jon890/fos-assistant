import Link from "next/link";
import { Badge } from "@fos/shared/components/ui/badge.tsx";
import {
  CONNECTOR_REMOVED_NOTICE,
  PRIVATE_VISIBILITY,
  type AdminAgent,
} from "@fos/shared/lib/agent.ts";

type Props = {
  agent: AdminAgent;
  currentUserId: number;
};

export function AgentCard({ agent, currentUserId }: Props) {
  return (
    <article className="rounded-md border border-border bg-card p-4">
      <div className="flex flex-wrap items-start justify-between gap-3">
        <h2 className="font-semibold">{agent.name}</h2>
        <div className="flex flex-wrap gap-2">
          <Badge variant="outline">
            {agent.visibility === PRIVATE_VISIBILITY ? "나만" : "그룹 공개"}
          </Badge>
          {agent.visibility === PRIVATE_VISIBILITY &&
          agent.ownerUserId !== currentUserId ? (
            <Badge variant="outline">다른 사람 것</Badge>
          ) : null}
          <Badge variant={agent.enabled ? "success" : "warning"}>
            {agent.enabled ? "사용 중" : "꺼짐"}
          </Badge>
          {agent.connectorRemoved ? (
            <Badge variant="warning">{CONNECTOR_REMOVED_NOTICE}</Badge>
          ) : null}
        </div>
      </div>
      <Link
        prefetch={false}
        href={`/admin/agents/${agent.code}`}
        className="touch-area mt-3 inline-block text-sm text-foreground underline underline-offset-4"
      >
        상세 보기
      </Link>
    </article>
  );
}
