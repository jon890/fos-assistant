import Link from "next/link";
import { Badge } from "@/components/ui/badge";
import { bindingStateLabel, type BoundAgent } from "@/lib/connection";

/**
 * 이 연결을 붙인 에이전트 목록이다. 연결을 마치면 비서나 독립 기능의 에이전트에 저절로 붙고, 다른 에이전트에 붙이고 떼는 일은 에이전트 화면에서 한다.
 */
export function BoundAgents({ bindings }: { bindings: BoundAgent[] }) {
  return (
    <section className="space-y-2" data-testid="connection-bindings">
      <h2 className="text-sm font-semibold">붙인 에이전트</h2>
      {bindings.length === 0 ? (
        <p className="text-sm text-muted-foreground">
          아직 이 연결을 쓰는 에이전트가 없어요.
        </p>
      ) : (
        <ul className="divide-y divide-border rounded-md border border-border">
          {bindings.map((binding) => (
            <li
              key={binding.agentCode}
              className="flex flex-wrap items-center justify-between gap-2 p-3 text-sm"
              data-testid="connection-binding"
            >
              <Link
                prefetch={false}
                href={`/agents/${binding.agentCode}`}
                className="min-w-0 break-all text-foreground underline underline-offset-4"
              >
                {binding.agentName}
              </Link>
              {binding.removed ||
              binding.restartRequired ||
              binding.status === "PENDING" ? (
                <Badge
                  variant={
                    binding.applyFailed && !binding.removed
                      ? "destructive"
                      : "warning"
                  }
                >
                  {bindingStateLabel(binding)}
                </Badge>
              ) : null}
            </li>
          ))}
        </ul>
      )}
    </section>
  );
}
