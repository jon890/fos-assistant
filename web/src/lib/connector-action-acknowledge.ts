import { callConnectorApi, type ConnectorAction } from "@/lib/connector-action";

/**
 * 결과를 모르는 줄이나 시스템이 실행하지 못한 줄을 확인했다고 적는다. 상태는 `UNKNOWN`, `REJECTED` 그대로이고 응답 줄의 `acknowledgedAt` 이 찬다.
 * 실행하지 못한 승인의 「닫기」 와 「다시 시도」 도 이 API 로 그 줄을 닫는다(work-tree 설계 「실행하지 못한 승인」).
 */
export const acknowledgeConnectorAction = (actionId: string) =>
  callConnectorApi<ConnectorAction>(
    `/api/connector-actions/${actionId}/acknowledge`,
    { method: "POST" },
  );
