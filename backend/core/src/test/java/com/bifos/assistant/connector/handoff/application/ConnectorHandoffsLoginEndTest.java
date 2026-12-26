package com.bifos.assistant.connector.handoff.application;

import static com.bifos.assistant.testsupport.TestCardBrowserKeys.cardKeys;
import com.bifos.assistant.connector.action.application.HandoffLoginDisplays;
import com.bifos.assistant.connector.action.application.HandoffOpenings;
import com.bifos.assistant.browser.simpleauth.application.SimpleAuths;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.connector.approval.application.PurchasePaymentExecutions;
import com.bifos.assistant.connector.approval.application.port.PaymentFlowHooks;
import com.bifos.assistant.browser.application.BrowserLeftTabs;
import com.bifos.assistant.browser.login.application.BrowserLogins;
import com.bifos.assistant.chat.conversation.application.CardPlaceMessages;
import com.bifos.assistant.chat.turn.application.ConversationNotices;
import com.bifos.assistant.connector.action.application.ConnectorBrowserKeptTabs;
import com.bifos.assistant.connector.action.domain.ActionHandoff;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.ConnectorActionBodyOpener;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.action.domain.type.HandoffOutcome;
import com.bifos.assistant.connector.connection.application.ConnectorCatalogCache;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.handoff.infra.ConnectorHandoffRepository;
import com.bifos.assistant.notification.application.NotificationService;
import com.bifos.assistant.proactive.check.application.ProactiveCheckGuard;
import com.bifos.assistant.orchestration.subtask.infra.DelegatedSubtaskRepository;
import com.bifos.assistant.usage.execution.application.ExecutionAgentQuery;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.scheduling.TaskScheduler;

/**
 * 로그인 넘기기가 어느 길로 닫히든 카드 로그인의 진행 기록을 끝내는지 본다. 진행 기록이 로그인 탭과 로그인 잠금을 놓는 하나뿐인 출구다
 * (docs/features/browser/in-chat-login/design.md 의 「PR1 카드 API」).
 */
@DisplayName("넘기기 닫기의 카드 로그인 끝내기")
class ConnectorHandoffsLoginEndTest {

    private static final Instant NOW = Instant.parse("2026-12-02T00:00:00Z");

    private final ConnectorHandoffRepository repository = mock(ConnectorHandoffRepository.class);
    private final TaskScheduler scheduler = mock(TaskScheduler.class);
    private final BrowserLogins logins = mock(BrowserLogins.class);
    private final SimpleAuths simpleAuths = mock(SimpleAuths.class);
    private final ConnectorHandoffs handoffs = handoffs(repository, scheduler, mock(ApplicationEventPublisher.class), logins, simpleAuths);


    /** 저장소와 예약, 사건, 로그인 기록만 받고 나머지는 대역인 닫기다. 단추 테스트도 닫을 때 나가는 사건을 보려고 쓴다. */
    static ConnectorHandoffs handoffs(ConnectorHandoffRepository repository, TaskScheduler scheduler, ApplicationEventPublisher events, BrowserLogins logins) {
        return handoffs(repository, scheduler, events, logins, mock(SimpleAuths.class));
    }


    private static ConnectorHandoffs handoffs(ConnectorHandoffRepository repository, TaskScheduler scheduler, ApplicationEventPublisher events,
        BrowserLogins logins, SimpleAuths simpleAuths) {
        return new ConnectorHandoffs(repository, mock(NotificationService.class), mock(ConversationNotices.class),
            mock(ConnectorCatalogCache.class), mock(BrowserLeftTabs.class), mock(ConnectorBrowserKeptTabs.class),
            scheduler, events, Clock.fixed(NOW, ZoneOffset.UTC),
            mock(CardPlaceMessages.class), mock(ExecutionAgentQuery.class), logins, simpleAuths, mock(ConnectorActionRepository.class), mock(ConnectorActionBodyOpener.class),
            mock(PurchasePaymentExecutions.class), mock(ProactiveCheckGuard.class), mock(HandoffOpenings.class),
            mock(HandoffLoginDisplays.class), new StaticListableBeanFactory().getBeanProvider(PaymentFlowHooks.class), mock(LoginReopens.class),
            cardKeys(), mock(DelegatedSubtaskRepository.class));
    }


    private ConnectorAction action(HandoffNeed need, UUID publicId) {
        ConnectorAction action = mock(ConnectorAction.class);
        when(action.id()).thenReturn(1L);
        when(action.userId()).thenReturn(7L);
        when(action.publicId()).thenReturn(publicId);
        when(action.handoff()).thenReturn(ActionHandoff.open(need, "TAB1", NOW));
        return action;
    }


    /** 스케줄러에 건 일을 바로 돌린다. */
    private void runScheduled() {
        when(scheduler.getClock()).thenReturn(Clock.fixed(NOW, ZoneOffset.UTC));
        when(scheduler.schedule(any(Runnable.class), any(Instant.class))).thenAnswer(call -> {
            ((Runnable)call.getArgument(0)).run();
            return null;
        });
    }


    @Test
    @DisplayName("로그인 넘기기를 「다 했어요」 로 닫으면 끝난 것으로, 다른 까닭이면 끝나지 않은 것으로 진행 기록을 끝낸다")
    void endsLoginProgress() {
        runScheduled();
        when(repository.close(anyList(), any(), any())).thenReturn(1);
        UUID done = UUID.randomUUID();
        UUID superseded = UUID.randomUUID();

        handoffs.close(action(HandoffNeed.LOGIN, done), false, HandoffOutcome.DONE);
        handoffs.close(action(HandoffNeed.LOGIN, superseded), true, HandoffOutcome.SUPERSEDED);

        verify(logins).end(done, true);
        verify(logins).end(superseded, false);
    }


    @Test
    @DisplayName("간편인증 넘기기를 닫으면 간편인증 진행 기록을 끝내고 카드 로그인 기록은 건드리지 않는다")
    void endsSimpleAuthProgress() {
        runScheduled();
        when(repository.close(anyList(), any(), any())).thenReturn(1);
        UUID done = UUID.randomUUID();
        UUID stopped = UUID.randomUUID();

        handoffs.close(action(HandoffNeed.SIMPLE_AUTH, done), false, HandoffOutcome.DONE);
        handoffs.close(action(HandoffNeed.SIMPLE_AUTH, stopped), true, HandoffOutcome.STOPPED);

        verify(simpleAuths).end(done, true);
        verify(simpleAuths).end(stopped, false);
        verify(logins, never()).end(any(), anyBoolean());
    }


    @Test
    @DisplayName("로그인이 아닌 넘기기와 이미 닫힌 넘기기는 진행 기록을 건드리지 않는다")
    void leavesOthersAlone() {
        runScheduled();
        when(repository.close(anyList(), any(), any())).thenReturn(1);
        handoffs.close(action(HandoffNeed.CAPTCHA, UUID.randomUUID()), false, HandoffOutcome.DONE);
        when(repository.close(anyList(), any(), any())).thenReturn(0);
        handoffs.close(action(HandoffNeed.LOGIN, UUID.randomUUID()), false, HandoffOutcome.DONE);

        verify(logins, never()).end(any(), anyBoolean());
    }
}
