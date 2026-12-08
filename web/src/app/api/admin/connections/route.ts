import { connectionResponse, connectorCall } from "@/lib/connection-route";
import { callContract } from "@/lib/control-plane";

export async function GET() {
  return connectionResponse(
    await connectorCall(
      () => callContract("get", "/api/v1/admin/connections"),
      "admin",
    ),
  );
}
