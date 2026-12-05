package com.bifos.assistant.connector.handoff.application;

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
import com.bifos.assistant.chat.turn.application.ConversationNotices;
import com.bifos.assistant.connector.action.domain.ActionHandoff;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.ControlPlaneActions;
import com.bifos.assistant.connector.action.domain.ServiceConnectArgs;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.action.domain.type.HandoffOutcome;
import com.bifos.assistant.connector.connection.infra.ConnectorConnectionRepository;
import com.bifos.assistant.connector.handoff.application.dto.HandoffCloseOutcome;
import com.bifos.assistant.connector.handoff.application.dto.HandoffCloseResult;
import com.bifos.assistant.connector.handoff.infra.ConnectorHandoffRepository;
import com.bifos.assistant.orchestration.application.SubtaskScheduler;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.usage.execution.infra.SubtaskExecutionRepository;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 연결만 부탁한 사이트 연결 카드의 닫기다(docs/features/connectors/chat-service-connection/design.md 의 「PR2 연결 끝과 이어 가기」). */
class HandoffButtonsConnectTest {

    private static final CurrentUser OWNER = new CurrentUser(7L, "dad@example.com", "아빠", 1L, UserRole.MEMBER);
    private final ConnectorHandoffRepository repository = mock(ConnectorHandoffRepository.class);
    private final ConnectorHandoffs handoffs = mock(ConnectorHandoffs.class);
    private final ConversationNotices conversations = mock(ConversationNotices.class);
    private final HandoffLoginContinuation continuation = mock(HandoffLoginContinuation.class);
    private final CardLoginFinish logins = mock(CardLoginFinish.class);
    private final HandoffButtons buttons = new HandoffButtons(repository, handoffs, mock(ConnectorConnectionRepository.class),
        mock(BrowserLeftTabs.class), conversations, continuation, logins, mock(SubtaskExecutionRepository.class), mock(SubtaskScheduler.class),
        mock(HandoffSiteNames.class), mock(HandoffStopReplies.class));


    private UUID card(boolean then) {
        UUID id = UUID.randomUUID();
        ConnectorAction action = mock(ConnectorAction.class);
        when(action.userId()).thenReturn(7L);
        when(action.conversationId()).thenReturn(40L);
        when(action.connectorId()).thenReturn(ControlPlaneActions.CONNECTOR_ID);
        when(action.toolName()).thenReturn(ControlPlaneActions.SERVICE_CONNECT);
        when(action.hermesTool()).thenReturn(ControlPlaneActions.hermesTool(ControlPlaneActions.SERVICE_CONNECT));
        when(action.argsJson()).thenReturn(new ServiceConnectArgs("timetreeapp.com", then).json());
        when(action.handoff()).thenReturn(ActionHandoff.open(HandoffNeed.LOGIN, "TAB1", Instant.parse("2026-12-03T00:00:00Z")));
        when(repository.findByPublicId(id)).thenReturn(Optional.of(action));
        when(handoffs.closeConnectOnly(action)).thenReturn(true);
        return id;
    }


    @Test
    @DisplayName("서버가 로그인 마침을 확인한 연결만 부탁한 카드는 글 없이 연결로 닫고 연결 알림 줄을 남긴다")
    void confirmedLoginEndsWithNotice() {
        UUID id = card(false);
        when(logins.loggedIn(7L, id)).thenReturn(true);

        assertThat(buttons.close(OWNER, 40L, id, HandoffCloseOutcome.DONE)).isEqualTo(HandoffCloseResult.CONNECTED);

        verify(conversations).post(40L, "연결됐어요. 이제 timetreeapp.com 일을 맡겨 주세요.");
        verify(continuation, never()).resume(eq(OWNER), anyLong(), any(), any(), any());
        verify(handoffs, never()).close(any(ConnectorAction.class), eq(false), eq(HandoffOutcome.DONE));
    }


    @Test
    @DisplayName("로그인 마침을 확인하지 못했거나 이어 갈 일이 있으면 연결 알림 줄을 남기지 않는다")
    void otherwiseNoConnectedNotice() {
        UUID unconfirmed = card(false);
        UUID then = card(true);
        when(logins.loggedIn(7L, then)).thenReturn(true);

        assertThat(buttons.close(OWNER, 40L, unconfirmed, HandoffCloseOutcome.DONE)).isNotEqualTo(HandoffCloseResult.CONNECTED);
        assertThat(buttons.close(OWNER, 40L, then, HandoffCloseOutcome.DONE)).isNotEqualTo(HandoffCloseResult.CONNECTED);

        verify(conversations, never()).post(anyLong(), anyString());
    }


    @Test
    @DisplayName("다른 요청이 먼저 닫았으면 연결 알림 줄 없이 이미 닫혔다고 답한다")
    void alreadyClosedLeavesNoNotice() {
        UUID id = card(false);
        when(logins.loggedIn(7L, id)).thenReturn(true);
        ConnectorAction action = repository.findByPublicId(id).orElseThrow();
        ActionHandoff open = action.handoff();
        ActionHandoff closed = mock(ActionHandoff.class);
        when(closed.need()).thenReturn(HandoffNeed.LOGIN);
        when(closed.closedAt()).thenReturn(Instant.parse("2026-12-03T00:01:00Z"));
        AtomicBoolean raced = new AtomicBoolean();
        when(handoffs.closeConnectOnly(action)).thenAnswer(call -> {
            raced.set(true);
            return false;
        });
        when(action.handoff()).thenAnswer(call -> raced.get() ? closed : open);

        assertThat(buttons.close(OWNER, 40L, id, HandoffCloseOutcome.DONE)).isEqualTo(HandoffCloseResult.ALREADY_CLOSED);
        verify(conversations, never()).post(anyLong(), anyString());
    }
}
