package com.bifos.assistant.connector.handoff.application;

import com.bifos.assistant.connector.handoff.application.dto.LoginContinuationRequest;
import static com.bifos.assistant.testsupport.TestCardBrowserKeys.cardKeys;
import static com.bifos.assistant.browser.domain.BrowserKeys.browser;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.application.BrowserLeftTabs;
import com.bifos.assistant.browser.login.application.CardLoginFinish;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.turn.application.ConversationNotices;
import com.bifos.assistant.browser.login.domain.type.LoginProof;
import com.bifos.assistant.connector.action.domain.ActionHandoff;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.ControlPlaneActions;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.action.domain.type.HandoffOutcome;
import com.bifos.assistant.connector.approval.application.port.PaymentFlowHooks;
import com.bifos.assistant.connector.connection.application.ConnectionReadyFollowUps;
import com.bifos.assistant.connector.connection.application.ConnectorConnectionService;
import com.bifos.assistant.connector.connection.domain.type.ToolRisk;
import com.bifos.assistant.connector.connection.infra.ConnectorConnectionRepository;
import com.bifos.assistant.connector.handoff.application.dto.HandoffCloseOutcome;
import com.bifos.assistant.connector.handoff.application.dto.HandoffCloseResult;
import com.bifos.assistant.connector.handoff.infra.ConnectorHandoffRepository;
import com.bifos.assistant.connector.offer.application.SubtaskOfferWaits;
import com.bifos.assistant.orchestration.subtask.application.SubtaskScheduler;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.usage.execution.infra.SubtaskExecutionRepository;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

/** 남긴 탭이 닫힌 로그인 카드의 「다 했어요」 다(docs/features/agent/multi-task-card/design.md 의 「대화가 넘어간 로그인 카드」). */
class HandoffButtonsLoginTabTest {

    private static final CurrentUser OWNER = new CurrentUser(7L, "dad@example.com", "아빠", 1L, UserRole.MEMBER);
    private static final Instant AT = Instant.parse("2026-12-07T05:19:04Z");
    private final ConnectorHandoffRepository repository = mock(ConnectorHandoffRepository.class);
    private final ConnectorHandoffs handoffs = mock(ConnectorHandoffs.class);
    private final BrowserLeftTabs tabs = mock(BrowserLeftTabs.class);
    private final ConversationNotices conversations = mock(ConversationNotices.class);
    private final HandoffLoginContinuation continuation = mock(HandoffLoginContinuation.class);
    private final CardLoginFinish logins = mock(CardLoginFinish.class);
    private final SubtaskExecutionRepository subtaskExecutions = mock(SubtaskExecutionRepository.class);
    private final HandoffSiteNames siteNames = mock(HandoffSiteNames.class);
    private final ChatMessageRepository messages = mock(ChatMessageRepository.class);
    private final HandoffLoginTurns loginTurns = mock(HandoffLoginTurns.class);
    private final HandoffButtons buttons = new HandoffButtons(repository, handoffs, mock(ConnectorConnectionRepository.class), tabs,
        conversations, continuation, logins, subtaskExecutions, mock(SubtaskScheduler.class), siteNames, mock(HandoffStopReplies.class),
        mock(ConnectorConnectionService.class), mock(HandoffLoginJudgeRuns.class), messages, loginTurns,
        mock(SubtaskOfferWaits.class), mock(ConnectionReadyFollowUps.class), new StaticListableBeanFactory().getBeanProvider(PaymentFlowHooks.class), cardKeys());


    /** 비서 turn 의 에이전트 브라우저 로그인 카드다. 남긴 탭은 이미 닫혔다. */
    private UUID goneLoginCard() {
        UUID id = UUID.randomUUID();
        ConnectorAction action = mock(ConnectorAction.class);
        when(action.publicId()).thenReturn(id);
        when(action.userId()).thenReturn(7L);
        when(action.conversationId()).thenReturn(40L);
        when(action.originExecutionId()).thenReturn(501L);
        when(action.connectorId()).thenReturn(ControlPlaneActions.CONNECTOR_ID);
        when(action.toolName()).thenReturn(ControlPlaneActions.BROWSER_LOGIN);
        when(action.hermesTool()).thenReturn(ControlPlaneActions.hermesTool(ControlPlaneActions.BROWSER_LOGIN));
        when(action.handoff()).thenReturn(ActionHandoff.open(HandoffNeed.LOGIN, "TAB1", AT));
        when(repository.findByPublicId(id)).thenReturn(Optional.of(action));
        when(tabs.gone(browser(7L), "TAB1", AT)).thenReturn(true);
        when(logins.confirmApproval(any(), any(), any(), any(), any())).thenReturn(LoginProof.UNCONFIRMED);
        when(siteNames.shown(action)).thenReturn("네이버 (naver.com)");
        when(siteNames.reference(action)).thenReturn("naver.com");
        when(handoffs.close(any(ConnectorAction.class), eq(false), any())).thenReturn(true);
        // 비서 turn 의 카드다. 모의 객체의 기본값 0 은 하위 작업 번호로 읽힌다
        when(subtaskExecutions.findSubtaskId(501L)).thenReturn(null);
        return id;
    }


    @Test
    @DisplayName("창 번호가 없는 예전 구매 카드는 사용자에게 주문서를 다시 준비하라고 알린다")
    void oldPurchaseCardRequiresFreshCheckout() {
        UUID id = goneLoginCard();
        var card = repository.findByPublicId(id).orElseThrow();
        when(card.risk()).thenReturn(ToolRisk.PURCHASE);
        when(card.status()).thenReturn(ActionStatus.WAITING);
        when(card.handoff()).thenReturn(ActionHandoff.open(HandoffNeed.DEVICE_CHECK, null, AT));

        assertThat(buttons.close(OWNER, 40L, id, HandoffCloseOutcome.DONE)).isEqualTo(HandoffCloseResult.UNAVAILABLE);
        verify(conversations).post(40L, HandoffButtons.PURCHASE_SCREEN_MISSING);
        verify(continuation, never()).resume(any());
    }


    @Test
    @DisplayName("탭이 닫혀 화면 확인을 지나간 로그인 카드는, 그 직후 브라우저가 내려가는 중이라 탭이 닫히지 않았다고 답해도 로그인을 마친 것으로 닫지 않는다")
    void changedGoneAnswerIsNotDone() {
        UUID id = goneLoginCard();
        when(tabs.gone(any(), any(), any())).thenReturn(true, false);
        when(logins.confirmApproval(any(), any(), any(), any(), any()))
            .thenAnswer(call -> ((BooleanSupplier)call.getArgument(4)).getAsBoolean() ? LoginProof.UNCONFIRMED : LoginProof.TRUSTED);
        when(continuation.resume(any())).thenAnswer(call -> {
            ((LoginContinuationRequest)call.getArgument(0)).close().getAsBoolean();
            return HandoffCloseResult.RESUMED;
        });

        buttons.close(OWNER, 40L, id, HandoffCloseOutcome.DONE);

        verify(handoffs).close(any(ConnectorAction.class), eq(false), eq(HandoffOutcome.DONE_UNCONFIRMED));
        verify(handoffs, never()).close(any(ConnectorAction.class), eq(false), eq(HandoffOutcome.DONE));
    }


    @Test
    @DisplayName("값 칸이라 사람의 말을 믿은 카드도 닫는 사이 탭이 닫혔으면 로그인을 마친 것으로 닫지 않는다")
    void trustedCardWithGoneTabIsNotDone() {
        UUID id = goneLoginCard();
        when(logins.confirmApproval(any(), any(), any(), any(), any())).thenReturn(LoginProof.TRUSTED);

        assertThat(buttons.close(OWNER, 40L, id, HandoffCloseOutcome.DONE)).isEqualTo(HandoffCloseResult.UNAVAILABLE);

        verify(handoffs).close(any(ConnectorAction.class), eq(false), eq(HandoffOutcome.UNAVAILABLE));
    }


    @Test
    @DisplayName("기기 인증 카드를 마치면 사용자 메시지 없이 서버가 이어 가고, 카드를 띄운 답이 아직 돌면 그 답이 끝날 때로 미룬다")
    void deviceCheckResumesOnServer() {
        UUID id = goneLoginCard();
        var card = repository.findByPublicId(id).orElseThrow();
        when(card.handoff()).thenReturn(ActionHandoff.open(HandoffNeed.DEVICE_CHECK, "TAB1", AT));
        when(tabs.gone(browser(7L), "TAB1", AT)).thenReturn(false);
        when(continuation.resumeWhenIdle(any(), any())).thenReturn(true);

        assertThat(buttons.close(OWNER, 40L, id, HandoffCloseOutcome.DONE)).isEqualTo(HandoffCloseResult.RESUMED);
        verify(continuation, never()).resume(any());
    }


    @Test
    @DisplayName("서버가 로그인 마침을 확인했으면 탭이 없어도 실패로 닫지 않고 같은 답을 이어 간다")
    void confirmedLoginContinuesWithoutTab() {
        UUID id = goneLoginCard();
        when(logins.confirmApproval(any(), any(), any(), any(), any())).thenReturn(LoginProof.CONFIRMED);
        when(continuation.resume(any())).thenReturn(HandoffCloseResult.RESUMED);

        assertThat(buttons.close(OWNER, 40L, id, HandoffCloseOutcome.DONE)).isEqualTo(HandoffCloseResult.RESUMED);

        verify(continuation).resume(any());
        verify(handoffs, never()).close(any(ConnectorAction.class), eq(false), eq(HandoffOutcome.UNAVAILABLE));
        verify(conversations, never()).post(anyLong(), anyString());
    }


    @Test
    @DisplayName("서버가 대신 닫는 로그인 카드는 카드를 띄운 답이 돌고 있을 수 있어 바로 이어 가지 않고 대화가 비면 이어 가도록 미룬다")
    void serverCloseDefersLoginContinuation() {
        UUID id = goneLoginCard();
        when(logins.confirmApproval(any(), any(), any(), any(), any())).thenReturn(LoginProof.CONFIRMED);
        when(continuation.resumeWhenIdle(any(), any())).thenReturn(true);

        assertThat(buttons.closeByServer(OWNER, repository.findByPublicId(id).orElseThrow()).result()).isEqualTo(HandoffCloseResult.RESUMED);

        verify(continuation).resumeWhenIdle(any(), any());
        verify(continuation, never()).resume(any());
    }


    @Test
    @DisplayName("사람이 카드를 둔 채 다음 메시지를 보냈으면 탭이 없어도 실패 알림 없이 닫고 옛 답을 이어 가지 않는다")
    void movedOnClosesQuietly() {
        UUID id = goneLoginCard();
        when(messages.existsByConversationIdAndRoleAndSenderUserIdAndCreatedAtAfter(40L, MessageRole.USER, 7L, AT)).thenReturn(true);

        assertThat(buttons.close(OWNER, 40L, id, HandoffCloseOutcome.DONE)).isEqualTo(HandoffCloseResult.ALREADY_CLOSED);

        verify(handoffs).close(any(ConnectorAction.class), eq(false), eq(HandoffOutcome.MOVED_ON));
        verify(continuation, never()).resume(any());
        verify(conversations, never()).post(anyLong(), anyString());
    }


    @Test
    @DisplayName("승인한 주문서 채우기가 로그인에서 멈춘 줄은 대화가 넘어가도 닫으면 승인이 이어 가므로 지금처럼 이어 갈 수 없다고 닫는다")
    void waitingApprovalKeepsUnavailable() {
        UUID id = goneLoginCard();
        when(repository.findByPublicId(id).orElseThrow().status()).thenReturn(ActionStatus.WAITING);
        when(messages.existsByConversationIdAndRoleAndSenderUserIdAndCreatedAtAfter(40L, MessageRole.USER, 7L, AT)).thenReturn(true);

        assertThat(buttons.close(OWNER, 40L, id, HandoffCloseOutcome.DONE)).isEqualTo(HandoffCloseResult.UNAVAILABLE);

        verify(handoffs, never()).close(any(ConnectorAction.class), eq(false), eq(HandoffOutcome.MOVED_ON));
    }


    @Test
    @DisplayName("하위 작업의 로그인 카드는 대화가 넘어가도 같은 줄의 일이라 지금처럼 이어 갈 수 없다고 닫는다")
    void subtaskCardKeepsUnavailable() {
        UUID id = goneLoginCard();
        when(subtaskExecutions.findSubtaskId(501L)).thenReturn(95L);
        when(messages.existsByConversationIdAndRoleAndSenderUserIdAndCreatedAtAfter(40L, MessageRole.USER, 7L, AT)).thenReturn(true);

        assertThat(buttons.close(OWNER, 40L, id, HandoffCloseOutcome.DONE)).isEqualTo(HandoffCloseResult.UNAVAILABLE);

        verify(handoffs).close(any(ConnectorAction.class), eq(false), eq(HandoffOutcome.UNAVAILABLE));
        verify(conversations).post(40L, HandoffButtons.TAB_GONE);
    }
}
