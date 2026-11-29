import type { ConnectorAction } from "@/lib/connector-action";

/**
 * 거절된 승인 카드의 한 줄이다. 맡긴 일을 그만둬 닫은 줄(`task_stopped`)은 그 까닭을 붙인다(single-chat-ui spec REQ9). 거절이 아니면 그리지 않는다.
 */
export function ApprovalRejected({ action }: { action: ConnectorAction }) {
  if (action.status !== "REJECTED") return null;
  return (
    <p
      data-testid="approval-rejected"
      className="text-sm text-muted-foreground"
    >
      {action.errorCode === "task_stopped"
        ? "일을 그만둬서 거절됐어요"
        : "거절됐어요"}
    </p>
  );
}
