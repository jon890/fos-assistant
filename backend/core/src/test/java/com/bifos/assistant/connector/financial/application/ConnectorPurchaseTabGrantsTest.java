package com.bifos.assistant.connector.financial.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.application.dto.BrowserTabScope;
import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.browser.domain.UserBrowser;
import com.bifos.assistant.browser.infra.repository.UserBrowserRepository;
import com.bifos.assistant.connector.action.application.CardBrowserKeys;
import com.bifos.assistant.connector.action.domain.ActionHandoff;
import com.bifos.assistant.connector.action.domain.ActionWaiting;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.action.infra.ConnectorActionExecutionRepository;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.connection.application.ConnectorManifests;
import com.bifos.assistant.connector.connection.domain.type.ToolRisk;
import com.bifos.assistant.crypto.domain.TextCipher;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;

class ConnectorPurchaseTabGrantsTest {

    @Test
    @DisplayName("같은 사용자와 대화에서 탭 이름이 같아도 다른 자리의 일은 승인한 구매 탭 허락을 쓰지 못한다")
    void refusesGrantFromAnotherSeat() {
        Long userId = 7L;
        Instant now = Instant.parse("2026-12-28T00:00:00Z");
        var scope = new BrowserTabScope(38L, null);
        var approvedWork = new BrowserKey(userId, "turn:1");
        var currentWork = new BrowserKey(userId, "turn:2");
        var actions = mock(ConnectorActionRepository.class);
        var contents = mock(ConnectorActionExecutionRepository.class);
        var browsers = mock(UserBrowserRepository.class);
        var keys = mock(CardBrowserKeys.class);
        var grants = new ConnectorPurchaseTabGrants(actions, contents, mock(TextCipher.class), mock(FinancialDigest.class),
            mock(ConnectorManifests.class), mock(PlatformTransactionManager.class), Clock.fixed(now, ZoneOffset.UTC), browsers, keys);

        var action = mock(ConnectorAction.class);
        var waiting = mock(ActionWaiting.class);
        when(action.risk()).thenReturn(ToolRisk.PURCHASE);
        when(action.userId()).thenReturn(userId);
        when(action.originExecutionId()).thenReturn(11L);
        when(action.waiting()).thenReturn(waiting);
        when(waiting.since()).thenReturn(now.minusSeconds(10));
        when(waiting.step()).thenReturn(ActionWaiting.AGENT);
        when(action.expiresAt()).thenReturn(now.plusSeconds(10));
        when(action.handoff()).thenReturn(ActionHandoff.tabOnly("T1", now.minusSeconds(10)));
        when(actions.findLatestInScope(userId, scope.conversationId(), ActionStatus.WAITING, null)).thenReturn(List.of(action));

        var current = mock(UserBrowser.class);
        var approved = mock(UserBrowser.class);
        when(current.id()).thenReturn(21L);
        when(current.screenSince()).thenReturn(now.minusSeconds(20));
        when(approved.id()).thenReturn(11L);
        when(browsers.find(currentWork)).thenReturn(Optional.of(current));
        when(browsers.find(approvedWork)).thenReturn(Optional.of(approved));
        when(keys.ofExecution(userId, 11L)).thenReturn(Optional.of(approvedWork));

        assertThat(grants.find(currentWork, scope, "T1")).isEmpty();
        verify(browsers).find(approvedWork);
        verifyNoInteractions(contents);
    }
}
