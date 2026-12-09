package com.bifos.assistant.connector.approval.presentation;

import com.bifos.assistant.agent.application.dto.AgentLabel;
import com.bifos.assistant.connector.action.application.dto.ConnectorActionView;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.action.domain.type.GrantPeriod;
import com.bifos.assistant.connector.approval.application.dto.ConnectorConversationGrantView;
import com.bifos.assistant.connector.approval.application.dto.ConnectorGrantView;
import com.bifos.assistant.connector.connection.domain.type.ToolRisk;
import com.bifos.assistant.shared.contract.common.ActionBrowserQueueView;
import com.bifos.assistant.shared.contract.common.ConnectorToolRisk;
import com.bifos.assistant.shared.contract.common.ActionStatusView;
import com.bifos.assistant.shared.contract.common.ActionView;
import com.bifos.assistant.shared.contract.common.AgentLabelView;
import com.bifos.assistant.shared.contract.common.BrowserQueueStateView;
import com.bifos.assistant.shared.contract.common.CheckoutActionSummary;
import com.bifos.assistant.shared.contract.common.ContentDraftActionSummary;
import com.bifos.assistant.shared.contract.common.FinancialActionSummary;
import com.bifos.assistant.shared.contract.common.PreparedActionDisplay;
import com.bifos.assistant.shared.contract.connectors.GrantView;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** 승인 줄과 상시 허락 경로의 요청과 응답 모양이다. 계약은 {@code docs/features/connectors/connector-policy/flow.md} 의 「플러그인 승인」 이 갖는다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class ConnectorActionDtos {

    /**
     * @param grant 승인하면서 그 도구에 줄 상시 허락의 기간. 주지 않으면 null
     * @param conversationGrant 승인하면서 그 도구를 이 대화에서 계속 허용하는가. {@code grant} 와 함께 줄 수 없다. 없으면 거짓이다
     */
    public record ApproveRequest(GrantPeriod grant, Boolean conversationGrant) {
    }


    public static ActionView actionView(ConnectorActionView action) {
        return actionView(action, null, null, null, null, null, null);
    }


    static ActionView actionView(ConnectorActionView action, ContentDraftActionSummary draft, FinancialActionSummary financial,
        AgentLabel requester, CheckoutActionSummary checkout, PreparedActionDisplay display, Long root) {
        var label = requester == null ? null : new AgentLabelView(requester.code(), requester.name(), requester.icon(), requester.color());
        var queue = action.browserQueue();
        return new ActionView(action.actionId(), action.connectorId(), action.toolName(), action.title(), risk(action.risk()),
            status(action.status()), action.argsJson(), action.resultText(), action.errorCode(), action.createdAt(), action.expiresAt(),
            action.grantAllowed(), action.hiddenArgs(), action.argLabels(), action.conversationGrantAllowed(), draft, financial,
            label, checkout, action.acknowledgedAt(), display, root, queue == null ? null : new ActionBrowserQueueView(BrowserQueueStateView.fromValue(queue.state()), queue.ahead()));
    }


    private static ConnectorToolRisk risk(ToolRisk risk) {
        return switch (risk) {
            case null -> null;
            case READ -> ConnectorToolRisk.READ;
            case SENSITIVE -> ConnectorToolRisk.SENSITIVE;
            case WRITE -> ConnectorToolRisk.WRITE;
            case DESTRUCTIVE -> ConnectorToolRisk.DESTRUCTIVE;
            case FINANCIAL -> ConnectorToolRisk.FINANCIAL;
            case PURCHASE -> ConnectorToolRisk.PURCHASE;
        };
    }


    private static ActionStatusView status(ActionStatus status) {
        return switch (status) {
            case null -> null;
            case PENDING -> ActionStatusView.PENDING;
            case EXECUTING -> ActionStatusView.EXECUTING;
            case SUCCEEDED -> ActionStatusView.SUCCEEDED;
            case FAILED -> ActionStatusView.FAILED;
            case UNKNOWN -> ActionStatusView.UNKNOWN;
            case WAITING -> ActionStatusView.WAITING;
            case REJECTED -> ActionStatusView.REJECTED;
            case EXPIRED -> ActionStatusView.EXPIRED;
        };
    }


    public static GrantView grantView(ConnectorGrantView grant) {
        return new GrantView(
            grant.grantId(), grant.connectorId(), grant.toolName(), grant.title(), grant.expiresAt());
    }


    /** @param agentName 대화의 에이전트와 다른 에이전트에 준 허락이면 그 이름. 아니면 null */
    public record ConversationGrantView(Long grantId, String title, Instant expiresAt, String agentName) {

        public static ConversationGrantView from(ConnectorConversationGrantView grant) {
            return new ConversationGrantView(grant.grantId(), grant.title(), grant.expiresAt(), grant.agentName());
        }
    }
}
