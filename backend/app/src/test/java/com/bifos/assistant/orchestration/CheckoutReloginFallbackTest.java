package com.bifos.assistant.orchestration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.login.application.BrowserLogins;
import com.bifos.assistant.browser.login.application.BrowserRelogin;
import com.bifos.assistant.connector.action.application.CardBrowserKeys;
import com.bifos.assistant.connector.action.application.ConnectorApprovalBrowser;
import com.bifos.assistant.connector.action.application.SavedLoginAlerts;
import com.bifos.assistant.connector.approval.application.ConnectorApprovalResume;
import com.bifos.assistant.connector.approval.application.dto.CheckoutLoginStopped;
import com.bifos.assistant.connector.handoff.application.CheckoutRelogins;
import com.bifos.assistant.connector.handoff.application.ConnectorHandoffs;
import com.bifos.assistant.connector.handoff.application.HandoffRelogins;
import com.bifos.assistant.connector.handoff.infra.ConnectorHandoffRepository;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.TrackingBackgroundTasks;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 승인한 주문서 채우기가 로그인에서 멈췄는데 다시 로그인을 시작하지 못한 길이 실제 트랜잭션의 커밋 뒤 단계에서도 알림을 남기는지 본다. 시작이 실패하게 승인
 * 브라우저만 대역으로 바꾸고 나머지는 실제 빈으로 묶는다.
 */
@BackendIntegrationTest
class CheckoutReloginFallbackTest extends SubtaskTestSupport {

    @Autowired
    ConnectorHandoffRepository actions;

    @Autowired
    ConnectorHandoffs handoffs;

    @Autowired
    HandoffRelogins relogins;

    @Autowired
    BrowserRelogin relogin;

    @Autowired
    BrowserLogins logins;

    @Autowired
    SavedLoginAlerts alerts;

    @Autowired
    ConnectorApprovalResume resumes;

    @Autowired
    TrackingBackgroundTasks tasks;

    @Autowired
    CardBrowserKeys keys;

    @Autowired
    TransactionTemplate transactions;


    @Test
    @DisplayName("커밋 뒤 단계에서 다시 로그인을 시작하지 못해도 로그인 카드 알림이 한 건 남고 진행 중 표시가 풀린다")
    void failedStartAfterCommitLeavesOneNotice() throws InterruptedException {
        AgentExecution origin = originTurn();
        UUID action = insertAction(origin.id(), origin.conversationId(), "WAITING", "LOGIN", null, null);
        ConnectorApprovalBrowser browser = mock(ConnectorApprovalBrowser.class);
        when(browser.continueInTurn(any(), any(), any(), any())).thenThrow(new IllegalStateException("start"));
        CheckoutRelogins checkout = new CheckoutRelogins(actions, handoffs, relogins, relogin, logins, alerts, resumes, tasks, browser, keys);

        transactions.executeWithoutResult(status -> TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                checkout.onStopped(new CheckoutLoginStopped(action, dad.id(), true));
            }
        }));
        tasks.awaitIdle(Duration.ofSeconds(10));

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM notification WHERE source_public_id = ?", Long.class, bytes(action))).isEqualTo(1);
        assertThat(relogins.running(action)).isFalse();
    }
}
