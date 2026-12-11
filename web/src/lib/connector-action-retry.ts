import { callConnectorApi, type ConnectorAction } from "@/lib/connector-action";

/** 실행하지 못한 승인의 「다시 시도」 응답이다. 서버가 대기 줄에 넣은 다시 시도 글의 번호와 닫은 승인 줄이다 */
export type ApprovalRetryResult = {
  pendingId: number;
  action: ConnectorAction;
};

/**
 * 실행하지 못한 승인 한 줄을 다시 시도한다(eval-screen-actions 설계 「다시 시도」). 서버가 다시 시도 글과 답장 대상을 만들어 그 대화의 대기 줄에
 * 넣고 그 줄을 닫는다. 대화 카드면 그 대화, 보드에서 들어왔으면 기본 대화를 준다.
 */
export const retryConnectorAction = (
  actionId: string,
  conversationId: string,
) =>
  callConnectorApi<ApprovalRetryResult>(
    `/api/work-tree/approvals/${actionId}/retry`,
    { method: "POST", body: { conversationId } },
  );
