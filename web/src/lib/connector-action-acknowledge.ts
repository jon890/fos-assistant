import { callConnectorApi, type ConnectorAction } from "@/lib/connector-action";

/** 결과를 모르는 줄을 확인했다고 적는다. 상태는 `UNKNOWN` 그대로이고 응답 줄의 `acknowledgedAt` 이 찬다. */
export const acknowledgeConnectorAction = (actionId: string) =>
  callConnectorApi<ConnectorAction>(
    `/api/connector-actions/${actionId}/acknowledge`,
    { method: "POST" },
  );
