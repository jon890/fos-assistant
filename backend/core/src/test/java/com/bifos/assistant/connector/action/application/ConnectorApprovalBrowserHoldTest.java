package com.bifos.assistant.connector.action.application;

import static com.bifos.assistant.browser.domain.BrowserKeys.browser;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import static com.bifos.assistant.testsupport.TestCardBrowserKeys.cardKeys;
import com.bifos.assistant.browser.application.UserBrowserRevival;
import com.bifos.assistant.browser.application.UserBrowserService;
import com.bifos.assistant.browser.lock.application.BrowserOwnership;
import com.bifos.assistant.browser.lock.application.BrowserQueuedApprovals;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.connection.application.ConnectorCatalogCache;
import com.bifos.assistant.orchestration.subtask.domain.BrowserTurnKeys;
import java.time.Clock;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** 요청 밖에서 계속 실행하는 승인(원고 저장 worker)이 끝날 때까지 브라우저 차례를 쥐는지 본다. 승인 실행이 끝날 때까지 다른 일이 브라우저를 쓰지 않게 하려는 것이다. */
class ConnectorApprovalBrowserHoldTest {
    private static final long OWNER = 7L;

    private final ConnectorActionRepository actions = mock(ConnectorActionRepository.class);
    private final BrowserQueuedApprovals queue = mock(BrowserQueuedApprovals.class);
    private final ConnectorApprovalBrowser browser = new ConnectorApprovalBrowser(actions, mock(ConnectorCatalogCache.class),
        mock(UserBrowserService.class), mock(BrowserOwnership.class), queue, Clock.systemUTC(), mock(UserBrowserRevival.class), cardKeys());


    @Test
    @DisplayName("접수한 원고 저장 줄은 차례를 백그라운드로 넘기고, 줄이 실행 중에서 벗어난 뒤에야 그 일이 끝나 차례가 풀린다")
    void holdsTurnUntilExecutionEnds() {
        UUID actionId = UUID.randomUUID();
        ConnectorAction action = mock(ConnectorAction.class);
        when(action.status()).thenReturn(ActionStatus.EXECUTING, ActionStatus.SUCCEEDED);
        when(actions.findByPublicId(actionId)).thenReturn(Optional.of(action));

        AtomicInteger refreshes = new AtomicInteger();

        when(queue.runningBrowser(BrowserTurnKeys.action(actionId))).thenReturn(Optional.of(browser(OWNER)));
        browser.holdWhileExecuting(OWNER, actionId, refreshes::incrementAndGet);

        ArgumentCaptor<Runnable> task = ArgumentCaptor.forClass(Runnable.class);
        verify(queue).handOff(eq(browser(OWNER)), eq(BrowserTurnKeys.action(actionId)), any(), task.capture());
        task.getValue().run();
        verify(actions, times(2)).findByPublicId(actionId);
        assertThat(refreshes).as("줄 상태를 볼 때마다 먼저 결과를 받아 본다").hasValue(2);
    }


    @Test
    @DisplayName("줄 상태를 읽다가 실패하면 끝난 것으로 보지 않고 차례를 쥔 채 다음 간격에 다시 읽는다")
    void keepsTurnWhenStateReadFails() {
        UUID actionId = UUID.randomUUID();
        ConnectorAction action = mock(ConnectorAction.class);
        when(action.status()).thenReturn(ActionStatus.SUCCEEDED);
        when(actions.findByPublicId(actionId)).thenThrow(new IllegalStateException("db")).thenReturn(Optional.of(action));

        when(queue.runningBrowser(BrowserTurnKeys.action(actionId))).thenReturn(Optional.of(browser(OWNER)));
        browser.holdWhileExecuting(OWNER, actionId, () -> {
        });

        ArgumentCaptor<Runnable> task = ArgumentCaptor.forClass(Runnable.class);
        verify(queue).handOff(eq(browser(OWNER)), eq(BrowserTurnKeys.action(actionId)), any(), task.capture());
        task.getValue().run();
        verify(actions, times(2)).findByPublicId(actionId);
    }


    @Test
    @DisplayName("결과 묻기가 실패하고 줄을 읽지 못하면 차례를 쥐고 기다리지 않고 바로 놓는다")
    void releasesWhenRowMissing() {
        UUID actionId = UUID.randomUUID();
        when(actions.findByPublicId(actionId)).thenReturn(Optional.empty());

        when(queue.runningBrowser(BrowserTurnKeys.action(actionId))).thenReturn(Optional.of(browser(OWNER)));
        browser.holdWhileExecuting(OWNER, actionId, () -> {
            throw new IllegalStateException("worker");
        });

        ArgumentCaptor<Runnable> task = ArgumentCaptor.forClass(Runnable.class);
        verify(queue).handOff(eq(browser(OWNER)), eq(BrowserTurnKeys.action(actionId)), any(), task.capture());
        task.getValue().run();
        verify(actions, times(1)).findByPublicId(actionId);
    }
}
