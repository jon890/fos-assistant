package com.bifos.assistant.connector.handoff.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.connector.action.application.AssistantLogins;
import com.bifos.assistant.connector.action.application.CardBrowserKeys;
import com.bifos.assistant.connector.action.domain.ActionHandoff;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.action.domain.type.HandoffOutcome;
import com.bifos.assistant.connector.handoff.application.dto.LoginContinuationRequest;
import com.bifos.assistant.connector.handoff.infra.ConnectorHandoffRepository;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.usage.execution.infra.SubtaskExecutionRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class CheckoutLoginsTest {

    private static final UUID CARD = UUID.fromString("00000000-0000-0000-0000-000000000007");
    private static final Long OWNER = 1L;
    private static final Long CONVERSATION = 3L;
    private static final Long ORIGIN = 5L;
    private static final BrowserKey KEY = new BrowserKey(OWNER, "turn:5");

    private final ConnectorHandoffRepository actions = mock(ConnectorHandoffRepository.class);
    private final ConnectorHandoffs handoffs = mock(ConnectorHandoffs.class);
    private final AssistantLogins assistant = mock(AssistantLogins.class);
    private final HandoffLoginContinuation continuation = mock(HandoffLoginContinuation.class);
    private final AppUserRepository users = mock(AppUserRepository.class);
    private final SubtaskExecutionRepository subtasks = mock(SubtaskExecutionRepository.class);
    private final CardBrowserKeys keys = mock(CardBrowserKeys.class);
    private final ConnectorAction action = mock(ConnectorAction.class);
    private final CheckoutLogins logins = new CheckoutLogins(actions, handoffs, assistant, continuation, users, subtasks, mock(BackgroundTasks.class), keys);


    @BeforeEach
    void stopAtLogin() {
        AppUser owner = mock(AppUser.class);
        when(owner.id()).thenReturn(OWNER);
        when(owner.role()).thenReturn(UserRole.MEMBER);
        when(users.findById(OWNER)).thenReturn(Optional.of(owner));
        when(action.publicId()).thenReturn(CARD);
        when(action.userId()).thenReturn(OWNER);
        when(action.conversationId()).thenReturn(CONVERSATION);
        when(action.originExecutionId()).thenReturn(ORIGIN);
        when(action.status()).thenReturn(ActionStatus.WAITING);
        when(action.handoff()).thenReturn(ActionHandoff.open(HandoffNeed.LOGIN, "TAB1", Instant.parse("2026-12-26T01:00:00Z")));
        when(actions.findByPublicId(CARD)).thenReturn(Optional.of(action));
        when(keys.of(action)).thenReturn(KEY);
        // 대역은 Long 을 0 으로 돌려줘 하위 작업으로 보인다
        when(subtasks.findSubtaskId(ORIGIN)).thenReturn(null);
        when(handoffs.close(action, false, HandoffOutcome.SUPERSEDED)).thenReturn(true);
    }


    @Test
    @DisplayName("저장한 로그인으로 해 볼 수 있으면 카드 없이 비서에게 로그인한 뒤 같은 승인을 이어 가라고 하고, 이어 갈 때 넘기기를 닫는다")
    void asksAssistantToSignIn() {
        when(assistant.stopped(KEY, ORIGIN, "TAB1")).thenReturn(true);
        when(continuation.resumeWhenIdle(any(), any())).thenReturn(true);

        logins.run(CARD, false);

        ArgumentCaptor<LoginContinuationRequest> sent = ArgumentCaptor.forClass(LoginContinuationRequest.class);
        verify(continuation).resumeWhenIdle(sent.capture(), any());
        assertThat(sent.getValue().text()).contains("[로그인 필요]", "approval_resume", "새로 승인받지 않는다");
        assertThat(sent.getValue().originExecutionId()).isEqualTo(ORIGIN);
        assertThat(sent.getValue().close().getAsBoolean()).isTrue();
        verify(handoffs).close(action, false, HandoffOutcome.SUPERSEDED);
        verify(handoffs, never()).announceCheckout(any(), anyBoolean());
    }


    @Test
    @DisplayName("저장한 로그인으로 해 볼 수 없으면 비서를 부르지 않고 로그인 카드를 띄운다")
    void showsCardWhenAssistantCannot() {
        logins.run(CARD, true);

        verify(handoffs).announceCheckout(action, true);
        verify(continuation, never()).resumeWhenIdle(any(), any());
    }


    @Test
    @DisplayName("비서에게 넘기지 못했으면 로그인 카드를 띄워 승인한 주문이 조용히 멈추지 않게 한다")
    void showsCardWhenContinuationFails() {
        when(assistant.stopped(KEY, ORIGIN, "TAB1")).thenReturn(true);
        when(continuation.resumeWhenIdle(any(), any())).thenThrow(new IllegalStateException("closed"));

        logins.run(CARD, false);

        verify(handoffs).announceCheckout(action, false);
    }


    @Test
    @DisplayName("하위 작업의 주문서는 넘기기만 닫아 그 하위 작업이 다시 돌게 하고 대화에 새 실행을 열지 않는다")
    void closesOnlyForSubtask() {
        when(assistant.stopped(KEY, ORIGIN, "TAB1")).thenReturn(true);
        when(subtasks.findSubtaskId(ORIGIN)).thenReturn(9L);

        logins.run(CARD, false);

        verify(handoffs).close(action, false, HandoffOutcome.SUPERSEDED);
        verify(continuation, never()).resumeWhenIdle(any(), any());
        verify(handoffs, never()).announceCheckout(any(), anyBoolean());
    }


    @Test
    @DisplayName("그사이 끝난 승인은 비서에게 넘기지도 카드를 띄우지도 않는다")
    void leavesEndedApproval() {
        when(action.status()).thenReturn(ActionStatus.FAILED);

        logins.run(CARD, false);

        verify(assistant, never()).stopped(any(), any(), any());
        verify(handoffs, never()).announceCheckout(any(), anyBoolean());
    }
}
