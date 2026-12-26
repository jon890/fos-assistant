import { AgentList } from "@/components/agent/agent-list";
import { CreateAgentDialog } from "@/components/agent/create-agent-dialog";
import { LoadFailure } from "@/components/ui/page-state";
import { callContract } from "@/lib/control-plane";

/**
 * 연결 화면 아래의 「함께 일하는 비서」 묶음이다(docs/features/platform/ui-redesign/spec.md 의 REQ8). 에이전트를 여는 자리다.
 * 서비스 목록과 따로 읽어, 읽지 못하면 이 묶음에만 안내를 보인다.
 */
export async function AgentGroup() {
  const result = await callContract("get", "/api/v1/agents");
  if (!result.ok) return <LoadFailure message={result.message} />;
  return (
    <div className="flex flex-col gap-3">
      <AgentList agents={result.data} />
      <div className="self-start">
        <CreateAgentDialog />
      </div>
    </div>
  );
}
