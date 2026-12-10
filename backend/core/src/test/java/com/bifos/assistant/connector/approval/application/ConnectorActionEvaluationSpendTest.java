package com.bifos.assistant.connector.approval.application;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.chat.turn.application.ConversationNotices;
import com.bifos.assistant.connector.action.application.BrowserApprovalWake;
import com.bifos.assistant.connector.action.application.ConnectorApprovalBrowser;
import com.bifos.assistant.connector.action.application.ConnectorWorkLogs;
import com.bifos.assistant.connector.action.application.ControlPlaneApprovals;
import com.bifos.assistant.connector.action.application.StoppedSubtaskActions;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.infra.ConnectorActionBodies;
import com.bifos.assistant.connector.action.infra.ConnectorActionExecutionRepository;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.action.infra.ConnectorConversationGrantRepository;
import com.bifos.assistant.connector.action.infra.ConnectorToolGrantRepository;
import com.bifos.assistant.connector.approval.application.port.OfferApprovals;
import com.bifos.assistant.connector.connection.application.ConnectorCatalogCache;
import com.bifos.assistant.connector.connection.domain.type.ToolRisk;
import com.bifos.assistant.connector.connection.infra.ConnectorBindingRepository;
import com.bifos.assistant.connector.connection.infra.ConnectorConnectionRepository;
import com.bifos.assistant.feedback.application.DecisionFeedbackRecorder;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient;
import com.bifos.assistant.notification.application.NotificationService;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Clock;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;

/**
 * 평가 전용 사용자의 구매와 금융 승인 카드 승인이 브라우저를 켜기 전에 거절되는지 본다(docs/features/admin/evaluation-user-access/design.md 의
 * 「구매와 금융 승인」). 판정 자리의 순서를 보려고 협력 객체를 대역으로 둔다. 실제 금융 줄의 거절은 {@code FinancialOrderOpeningTest} 가 본다.
 */
class ConnectorActionEvaluationSpendTest {

    private static final UUID ACTION = UUID.randomUUID();
    private static final CurrentUser EVALUATION = new CurrentUser(7L, "evaluation@quality.invalid", "평가 사용자", 1L, UserRole.MEMBER);

    private final ConnectorActionRepository actions = mock(ConnectorActionRepository.class);
    private final AppUserRepository users = mock(AppUserRepository.class);
    private final ConnectorFinancialApproval financialApproval = mock(ConnectorFinancialApproval.class);
    private final ConnectorApprovalBrowser approvalBrowser = mock(ConnectorApprovalBrowser.class);
    private ConnectorActionService service;


    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        service = new ConnectorActionService(actions, mock(ConnectorActionExecutionRepository.class), mock(ConnectorToolGrantRepository.class),
            mock(ConnectorConversationGrantRepository.class), mock(ConversationRepository.class), mock(AgentRepository.class),
            mock(ConnectorConnectionRepository.class), mock(ConnectorBindingRepository.class), users, mock(ConnectorCatalogCache.class),
            mock(HermesConnectorClient.class), mock(LiveProperties.class), mock(ApplicationEventPublisher.class), mock(NotificationService.class),
            mock(ConversationNotices.class), mock(DecisionFeedbackRecorder.class), mock(ConnectorActionBodies.class), financialApproval,
            mock(ControlPlaneApprovals.class), approvalBrowser, mock(BrowserApprovalWake.class), mock(PlatformTransactionManager.class),
            Clock.systemUTC(), mock(ConnectorWorkLogs.class), mock(StoppedSubtaskActions.class), mock(OfferApprovals.class),
            mock(PurchasePaymentExecutions.class));
        AppUser evaluation = AppUser.of(EVALUATION.email(), "평가 사용자", 1L, UserRole.MEMBER);
        ReflectionTestUtils.setField(evaluation, "evaluation", true);
        when(users.findById(7L)).thenReturn(Optional.of(evaluation));
        when(approvalBrowser.require(any(), any())).thenReturn(true);
    }


    @Test
    @DisplayName("평가 전용 사용자가 자기 구매 카드를 승인하면 EVALUATION_SPEND_FORBIDDEN 이고 브라우저를 켜거나 차례 줄에 서지 않으며 금융 승인도 부르지 않는다")
    void refusesBeforeBrowser() {
        row(7L, ToolRisk.PURCHASE);

        assertCode(ErrorCode.EVALUATION_SPEND_FORBIDDEN);
        verify(approvalBrowser, never()).require(any(), any());
        verify(approvalBrowser, never()).approveInTurn(any(), any(), any());
        verify(financialApproval, never()).approve(any(), any());
    }


    @Test
    @DisplayName("평가 전용 사용자도 남의 금융 줄은 403 이 아니라 지금처럼 없는 줄과 같은 응답이다")
    void othersRowStaysNotFound() {
        row(8L, ToolRisk.FINANCIAL);
        when(approvalBrowser.require(any(), any())).thenReturn(false);

        assertCode(ErrorCode.CONNECTOR_ACTION_NOT_FOUND);
        verify(financialApproval, never()).approve(any(), any());
    }


    private void row(Long owner, ToolRisk risk) {
        ConnectorAction action = mock(ConnectorAction.class);
        when(action.userId()).thenReturn(owner);
        when(action.risk()).thenReturn(risk);
        when(actions.findByPublicId(ACTION)).thenReturn(Optional.of(action));
    }


    private void assertCode(ErrorCode code) {
        assertThatThrownBy(() -> service.approve(EVALUATION, ACTION, null, false))
            .isInstanceOf(ApiException.class)
            .extracting(ex -> ((ApiException)ex).code())
            .isEqualTo(code);
    }
}
