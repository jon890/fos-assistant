import { AdminAgentDetail } from "@fos/admin/components/agent/admin-agent-detail.tsx";
import { loadAgentDetail } from "@/components/agent/agent-detail-loader";
import { callContract } from "@/lib/control-plane";

export default async function AdminAgentDetailPage({
  params,
}: {
  params: Promise<{ code: string }>;
}) {
  const { code } = await params;
  return loadAgentDetail(code, {
    read: (code) =>
      Promise.all([
        callContract("get", "/api/v1/admin/agents"),
        callContract("get", "/api/v1/admin/agents/{code}/tools", {
          params: { code },
        }),
        callContract("get", "/api/v1/admin/agents/{code}/skills", {
          params: { code },
        }),
      ]),
    render: (detail, agent) => (
      <AdminAgentDetail detail={detail} agent={agent} />
    ),
  });
}
