package com.bifos.assistant.connector.approval.presentation;

import com.bifos.assistant.agent.application.dto.AgentLabel;
import com.bifos.assistant.connector.approval.application.dto.PreparedActionDisplay;
import com.bifos.assistant.connector.action.application.dto.ConnectorActionView;
import com.bifos.assistant.connector.contentdraft.application.dto.ContentDraftActionSummary;
import com.bifos.assistant.connector.approval.application.dto.ConnectorConversationGrantView;
import com.bifos.assistant.connector.approval.application.dto.ConnectorGrantView;
import com.bifos.assistant.connector.approval.application.dto.CheckoutActionSummary;
import com.bifos.assistant.connector.approval.application.dto.FinancialActionSummary;
import com.bifos.assistant.connector.approval.application.dto.FinancialLimitChangeSummary;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.action.domain.type.GrantPeriod;
import com.bifos.assistant.connector.connection.domain.type.ToolRisk;
import java.time.Instant;
import java.util.UUID;
import java.util.Map;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** 승인 줄과 상시 허락 경로의 요청과 응답 모양이다. 계약은 {@code docs/features/connectors/connector-policy/README.md} 의 「플러그인 승인」 이 갖는다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class ConnectorActionDtos {

    /**
     * @param grant 승인하면서 그 도구에 줄 상시 허락의 기간. 주지 않으면 null
     * @param conversationGrant 승인하면서 그 도구를 이 대화에서 계속 허용하는가. {@code grant} 와 함께 줄 수 없다. 없으면 거짓이다
     */
    public record ApproveRequest(GrantPeriod grant, Boolean conversationGrant) {
    }

    /**
     * 주인에게만 내는 승인 줄이다. 가린 인자와 결과를 담는다.
     *
     * @param contentDraft 원고 저장 job 이 연결된 줄의 요약. 일반 줄은 null
     * @param financial 금융 줄의 승인 카드 요약. 금융 줄이 아니면 null
     * @param limitChange 주문 상한 변경 줄의 카드 요약. 그 줄이 아니면 null
     * @param checkout 주문서 준비 줄의 카드 요약. 그 줄이 아니면 null
     * @param requestedBy 대화의 에이전트와 다른 에이전트가 요청한 줄이면 그 에이전트의 이름표. 아니거나 대화를 모르는 응답(승인과
     * 거절)이면 null
     * @param acknowledgedAt 결과를 모르는 줄을 주인이 확인한 시각. 확인하지 않았으면 null
     * @param rootExecutionId 그 줄을 띄운 실행 트리의 루트 번호. 대화 목록에서만 싣고 그 밖의 응답은 null
     */
    public record ActionView(
        UUID actionId,
        String connectorId,
        String toolName,
        String title,
        ToolRisk risk,
        ActionStatus status,
        String argsJson,
        String resultText,
        String errorCode,
        Instant createdAt,
        Instant expiresAt,
        boolean grantAllowed,
        boolean hiddenArgs,
        Map<String, String> argLabels,
        boolean conversationGrantAllowed,
        ContentDraftActionSummary contentDraft,
        FinancialActionSummary financial,
        FinancialLimitChangeSummary limitChange,
        AgentLabel requestedBy,
        CheckoutActionSummary checkout,
        Instant acknowledgedAt,
        PreparedActionDisplay display,
        Long rootExecutionId) {

        public static ActionView from(ConnectorActionView action) {
            return from(action, null);
        }


        public static ActionView from(ConnectorActionView action, ContentDraftActionSummary contentDraft) {
            return from(action, contentDraft, null);
        }


        public static ActionView from(
            ConnectorActionView action, ContentDraftActionSummary contentDraft, FinancialActionSummary financial) {
            return from(action, contentDraft, financial, null);
        }


        public static ActionView from(ConnectorActionView action, ContentDraftActionSummary contentDraft,
            FinancialActionSummary financial, FinancialLimitChangeSummary limitChange) {
            return from(action, contentDraft, financial, limitChange, null);
        }


        public static ActionView from(ConnectorActionView action, ContentDraftActionSummary contentDraft,
            FinancialActionSummary financial, FinancialLimitChangeSummary limitChange, AgentLabel requestedBy) {
            return new ActionView(
                action.actionId(),
                action.connectorId(),
                action.toolName(),
                action.title(),
                action.risk(),
                action.status(),
                action.argsJson(),
                action.resultText(),
                action.errorCode(),
                action.createdAt(),
                action.expiresAt(),
                action.grantAllowed(),
                action.hiddenArgs(),
                action.argLabels(),
                action.conversationGrantAllowed(),
                contentDraft,
                financial,
                limitChange,
                requestedBy,
                null,
                action.acknowledgedAt(), null, null);
        }


        /** 주문서 준비 줄의 카드 요약을 붙인다. 없으면 null 이다. */
        public ActionView withCheckout(CheckoutActionSummary summary) {
            return new ActionView(actionId, connectorId, toolName, title, risk, status, argsJson, resultText, errorCode, createdAt,
                expiresAt, grantAllowed, hiddenArgs, argLabels, conversationGrantAllowed, contentDraft, financial, limitChange,
                requestedBy, summary, acknowledgedAt, display, rootExecutionId);
        }


        public ActionView withDisplay(PreparedActionDisplay summary) {
            return new ActionView(actionId, connectorId, toolName, title, risk, status, argsJson, resultText, errorCode, createdAt,
                expiresAt, grantAllowed, hiddenArgs, argLabels, conversationGrantAllowed, contentDraft, financial, limitChange,
                requestedBy, checkout, acknowledgedAt, summary, rootExecutionId);
        }


        /** 그 줄을 띄운 실행 트리의 루트 번호를 붙인다. 웹이 카드를 그 답에 맞춘다. */
        public ActionView withRoot(Long root) {
            return new ActionView(actionId, connectorId, toolName, title, risk, status, argsJson, resultText, errorCode, createdAt,
                expiresAt, grantAllowed, hiddenArgs, argLabels, conversationGrantAllowed, contentDraft, financial, limitChange,
                requestedBy, checkout, acknowledgedAt, display, root);
        }
    }

    public record GrantView(Long grantId, String connectorId, String toolName, String title, Instant expiresAt) {

        public static GrantView from(ConnectorGrantView grant) {
            return new GrantView(
                grant.grantId(), grant.connectorId(), grant.toolName(), grant.title(), grant.expiresAt());
        }
    }

    /** @param agentName 대화의 에이전트와 다른 에이전트에 준 허락이면 그 이름. 아니면 null */
    public record ConversationGrantView(Long grantId, String title, Instant expiresAt, String agentName) {

        public static ConversationGrantView from(ConnectorConversationGrantView grant) {
            return new ConversationGrantView(grant.grantId(), grant.title(), grant.expiresAt(), grant.agentName());
        }
    }
}
