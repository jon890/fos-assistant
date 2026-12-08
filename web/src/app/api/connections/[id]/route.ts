import { callContract } from "@/lib/control-plane";
import {
  connectionResponse,
  connectorCall,
  invalidConnectionRequest,
  isConnectorId,
  readValuesBody,
} from "@/lib/connection-route";
import type { ConnectorConnection } from "@/lib/connection";

type Context = { params: Promise<{ id: string }> };

export async function GET(_: Request, { params }: Context) {
  const { id } = await params;
  if (!isConnectorId(id)) return invalidConnectionRequest();
  return connectionResponse(
    await connectorCall<ConnectorConnection>(
      () => callContract("get", "/api/v1/connections/{id}", { params: { id } }),
      "connection",
    ),
  );
}

export async function POST(request: Request, { params }: Context) {
  const { id } = await params;
  if (!isConnectorId(id)) return invalidConnectionRequest();
  const values = await readValuesBody(request);
  if (!values) return invalidConnectionRequest();
  return connectionResponse(
    await connectorCall<ConnectorConnection>(
      () =>
        callContract("post", "/api/v1/connections/{id}", {
          params: { id },
          body: { values },
        }),
      "connection",
    ),
  );
}

export async function DELETE(_: Request, { params }: Context) {
  const { id } = await params;
  if (!isConnectorId(id)) return invalidConnectionRequest();
  return connectionResponse(
    await connectorCall<ConnectorConnection>(
      () =>
        callContract("delete", "/api/v1/connections/{id}", {
          params: { id },
        }),
      "connection",
    ),
  );
}
