import { NextResponse } from "next/server";
import {
  connectionResponse,
  connectorCall,
  invalidConnectionRequest,
  isConnectorId,
} from "@/lib/connection-route";
import { AGENT_CODE_PATTERN } from "@/lib/agent";
import type { AgentConnectionView } from "@/lib/agent-connection";
import { callContract } from "@/lib/control-plane";

type Context = { params: Promise<{ code: string; connectorId: string }> };
const PATH = "/api/v1/agents/{code}/connections/{connectorId}";

async function target(context: Context) {
  const { code, connectorId } = await context.params;
  return AGENT_CODE_PATTERN.test(code) && isConnectorId(connectorId)
    ? { code, connectorId }
    : null;
}

/** 내 연결을 그 에이전트에 붙인다. 요청 본문은 받지 않는다. */
export async function PUT(_: Request, context: Context) {
  const params = await target(context);
  if (params === null) return invalidConnectionRequest();
  return connectionResponse(
    await connectorCall<AgentConnectionView>(
      () => callContract("put", PATH, { params }),
      "agentConnection",
    ),
  );
}

/** 그 에이전트에서 연결을 뗀다. 성공하면 본문 없이 204 다. */
export async function DELETE(_: Request, context: Context) {
  const params = await target(context);
  if (params === null) return invalidConnectionRequest();
  const result = await connectorCall<null>(
    () => callContract("delete", PATH, { params }),
    "none",
  );
  if (!result.ok) return connectionResponse(result);
  return new NextResponse(null, { status: 204 });
}
