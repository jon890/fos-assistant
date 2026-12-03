package com.bifos.assistant.connector.handoff.application;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.application.BrowserHumanHold;
import com.bifos.assistant.browser.application.BrowserLeftTabs;
import com.bifos.assistant.browser.login.application.BrowserLogins;
import com.bifos.assistant.chat.turn.application.ConversationNotices;
import com.bifos.assistant.connector.action.application.ConnectorBrowserKeptTabs;
import com.bifos.assistant.connector.action.domain.ActionHandoff;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.ServiceConnectArgs;
import com.bifos.assistant.connector.action.domain.ControlPlaneActions;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.action.domain.type.HandoffOutcome;
import com.bifos.assistant.connector.action.application.ConnectorActionRoots;
import com.bifos.assistant.connector.connection.application.ConnectorCatalogCache;
import com.bifos.assistant.connector.handoff.infra.ConnectorHandoffRepository;
import com.bifos.assistant.notification.application.NotificationService;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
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
    private final ConversationNotices conversations = mock(ConversationNotices.class);
    private final ConnectorHandoffs handoffs = new ConnectorHandoffs(repository, mock(NotificationService.class), conversations,
        mock(ConnectorCatalogCache.class), mock(BrowserHumanHold.class), mock(BrowserLeftTabs.class), mock(ConnectorBrowserKeptTabs.class),
        scheduler, mock(ApplicationEventPublisher.class), Clock.fixed(NOW, ZoneOffset.UTC),
        mock(ConnectorActionRoots.class), logins);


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
    @DisplayName("로그인이 아닌 넘기기와 이미 닫힌 넘기기는 진행 기록을 건드리지 않는다")
    void leavesOthersAlone() {
        runScheduled();
        when(repository.close(anyList(), any(), any())).thenReturn(1);
        handoffs.close(action(HandoffNeed.CAPTCHA, UUID.randomUUID()), false, HandoffOutcome.DONE);
        when(repository.close(anyList(), any(), any())).thenReturn(0);
        handoffs.close(action(HandoffNeed.LOGIN, UUID.randomUUID()), false, HandoffOutcome.DONE);

        verify(logins, never()).end(any(), anyBoolean());
    }


    /** 대화에서 부탁한 사이트 연결의 로그인 카드 줄이다. */
    private ConnectorAction connectCard(boolean then) {
        ConnectorAction action = action(HandoffNeed.LOGIN, UUID.randomUUID());
        when(action.conversationId()).thenReturn(40L);
        when(action.connectorId()).thenReturn(ControlPlaneActions.CONNECTOR_ID);
        when(action.toolName()).thenReturn(ControlPlaneActions.SERVICE_CONNECT);
        when(action.hermesTool()).thenReturn(ControlPlaneActions.hermesTool(ControlPlaneActions.SERVICE_CONNECT));
        when(action.argsJson()).thenReturn(new ServiceConnectArgs("timetreeapp.com", then).json());
        return action;
    }


    @Test
    @DisplayName("연결만 부탁한 사이트 연결 카드가 끝나면 연결 알림 줄을 한 번 남기고, 이어 갈 일이 있거나 그만두면 남기지 않는다")
    void connectedNoticeOnlyForConnectOnly() {
        runScheduled();
        when(repository.close(anyList(), any(), any())).thenReturn(1);

        handoffs.close(connectCard(false), false, HandoffOutcome.DONE);
        handoffs.close(connectCard(true), false, HandoffOutcome.DONE);
        handoffs.close(connectCard(false), false, HandoffOutcome.STOPPED);

        verify(conversations, times(1)).post(40L, "연결됐어요. 이제 timetreeapp.com 일을 맡겨 주세요.");
        verify(conversations, times(1)).post(anyLong(), anyString());
    }
}
