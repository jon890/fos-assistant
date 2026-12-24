import { agentToolEnabledRoute } from "@/lib/agent-tools-route";

export async function PUT(
  request: Request,
  context: { params: Promise<{ code: string; name: string }> },
) {
  return agentToolEnabledRoute(request, context, false);
}
