import { AdminAgentDetail } from "@fos/admin/components/agent/admin-agent-detail.tsx";
import { readAdminAgentDetail } from "@fos/admin/lib/agent-detail.ts";
import { loadAgentDetail } from "@/components/agent/agent-detail-loader";
import { callControlPlane } from "@/lib/control-plane";

export default async function AdminAgentDetailPage({
  params,
}: {
  params: Promise<{ code: string }>;
}) {
  const { code } = await params;
  return loadAgentDetail(code, {
    read: (code) => readAdminAgentDetail(callControlPlane, code),
    render: (detail, agent) => (
      <AdminAgentDetail detail={detail} agent={agent} />
    ),
  });
}
