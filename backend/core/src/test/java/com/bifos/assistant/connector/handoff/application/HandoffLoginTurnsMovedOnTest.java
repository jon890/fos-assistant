package com.bifos.assistant.connector.handoff.application;

import static com.bifos.assistant.testsupport.TestCardBrowserKeys.cardKeys;
import static com.bifos.assistant.browser.domain.BrowserKeys.browser;
import com.bifos.assistant.browser.application.BrowserLoginHold;
import com.bifos.assistant.browser.lock.application.BrowserHumanCharge;
import com.bifos.assistant.orchestration.plan.application.WorkPlanStarts;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.browser.application.BrowserLeftTabs;
import com.bifos.assistant.browser.lock.application.BrowserTurns;
import com.bifos.assistant.browser.login.application.BrowserLogins;
import com.bifos.assistant.browser.login.application.CardLoginFinish;
import com.bifos.assistant.connector.action.domain.ActionHandoff;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.ControlPlaneActions;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.action.domain.type.HandoffOutcome;
import com.bifos.assistant.connector.connection.application.ConnectorCatalogCache;
import com.bifos.assistant.connector.connection.domain.ConnectorBinding;
import com.bifos.assistant.connector.connection.domain.ConnectorConnection;
import com.bifos.assistant.connector.connection.infra.ConnectorBindingRepository;
import com.bifos.assistant.connector.handoff.application.port.ContinuedRoots;
import com.bifos.assistant.connector.handoff.config.WorkLoopSettings;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.connector.handoff.infra.ConnectorHandoffRepository;
import com.bifos.assistant.hermes.domain.ConnectorManifest;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;

/** 대화가 넘어간 로그인 카드의 사이트 키 판정이다(docs/features/agent/multi-task-card/design.md 의 「대화가 넘어간 로그인 카드」). */
class HandoffLoginTurnsMovedOnTest {

    private static final Long USER = 7L;
    private static final Long CONVERSATION = 40L;
    private static final String NAVER_LOGIN = "https://nid.naver.com/nidlogin.login";

    private final ConnectorHandoffRepository handoffs = mock(ConnectorHandoffRepository.class);
    private final AgentExecutionRepository executions = mock(AgentExecutionRepository.class);
    private final ConnectorHandoffs closer = mock(ConnectorHandoffs.class);
    private final CardLoginFinish loginFinish = mock(CardLoginFinish.class);
    private final BrowserLogins logins = mock(BrowserLogins.class);
    private final BrowserLeftTabs tabs = mock(BrowserLeftTabs.class);
    private final ConnectorCatalogCache catalog = mock(ConnectorCatalogCache.class);
    private final BrowserTurns turns = mock(BrowserTurns.class);
    private final AgentRepository agents = mock(AgentRepository.class);
    private final ConnectorBindingRepository bindings = mock(ConnectorBindingRepository.class);
    private final HandoffLoginTurns moved = new HandoffLoginTurns(executions, turns, handoffs, closer, loginFinish, logins, tabs, catalog,
        agents, bindings, mock(WorkPlanStarts.class), mock(ApplicationEventPublisher.class), mock(ContinuedRoots.class), Clock.systemUTC(),
        LiveProperties.fixed(WorkLoopSettings.class, new WorkLoopSettings(false)), mock(BrowserHumanCharge.class),
        mock(BrowserLoginHold.class), cardKeys());
    private final AgentExecution later = execution(200L, null);


    private static AgentExecution execution(Long rootId, Long subtaskId) {
        AgentExecution execution = mock(AgentExecution.class);
        when(execution.id()).thenReturn(rootId);
        when(execution.userId()).thenReturn(USER);
        when(execution.conversationId()).thenReturn(CONVERSATION);
        when(execution.treeRootId()).thenReturn(rootId);
        when(execution.subtaskId()).thenReturn(subtaskId);
        return execution;
    }


    /** 그 실행이 띄운 열린 로그인 카드를 대화의 열린 넘기기로 둔다. */
    private ConnectorAction card(String connectorId, AgentExecution origin, String tab) {
        Long originId = origin.id();
        ConnectorAction action = mock(ConnectorAction.class);
        UUID id = UUID.randomUUID();
        when(action.publicId()).thenReturn(id);
        when(action.userId()).thenReturn(USER);
        when(action.connectorId()).thenReturn(connectorId);
        when(action.toolName()).thenReturn(ControlPlaneActions.BROWSER_LOGIN);
        when(action.originExecutionId()).thenReturn(originId);
        when(action.handoff()).thenReturn(ActionHandoff.open(HandoffNeed.LOGIN, tab, Instant.parse("2026-12-07T05:19:04Z")));
        when(executions.findById(originId)).thenReturn(Optional.of(origin));
        when(handoffs.findOpen(CONVERSATION, USER)).thenReturn(List.of(action));
        when(closer.close(action, false, HandoffOutcome.MOVED_ON)).thenReturn(true);
        return action;
    }


    private void pluginDeclares(String connectorId, String loginUrl) {
        ConnectorManifest manifest = mock(ConnectorManifest.class);
        when(manifest.ownerBrowserLoginUrl()).thenReturn(loginUrl);
        when(catalog.find(connectorId)).thenReturn(Optional.of(manifest));
    }


    @Test
    @DisplayName("에이전트 브라우저 도구의 로그인 카드는 카드 로그인 기록의 사이트로 보고, 같은 등록 도메인의 다른 호스트를 쓰면 닫고 로그인 기록과 차례를 놓는다")
    void closesByLoginEntrySite() {
        ConnectorAction action = card(ControlPlaneActions.CONNECTOR_ID, execution(100L, null), "T1");
        when(logins.site(browser(USER), action.publicId())).thenReturn(Optional.of("naver.com"));

        moved.siteUsed(later, "https://shopping.naver.com/home");

        verify(closer).close(action, false, HandoffOutcome.MOVED_ON);
        verify(loginFinish).release(action.publicId(), false);
        verify(turns).refresh(USER);
        verify(tabs, never()).url(any(), any(), any());
    }


    @Test
    @DisplayName("카드 로그인 기록이 없으면 남긴 탭의 지금 주소로 사이트를 읽는다")
    void fallsBackToTabAddress() {
        ConnectorAction action = card(ControlPlaneActions.CONNECTOR_ID, execution(100L, null), "T1");
        when(logins.site(browser(USER), action.publicId())).thenReturn(Optional.empty());
        when(tabs.url(browser(USER), "T1", action.handoff().at())).thenReturn(Optional.of(NAVER_LOGIN));

        moved.siteUsed(later, "www.naver.com");

        verify(closer).close(action, false, HandoffOutcome.MOVED_ON);
    }


    @Test
    @DisplayName("플러그인의 로그인 카드는 그 플러그인이 선언한 로그인 주소의 사이트로 본다")
    void pluginCardUsesDeclaredLoginSite() {
        ConnectorAction action = card("naver-shopping", execution(100L, null), "T1");
        pluginDeclares("naver-shopping", NAVER_LOGIN);

        moved.siteUsed(later, "https://www.naver.com/");

        verify(closer).close(action, false, HandoffOutcome.MOVED_ON);
    }


    @Test
    @DisplayName("맡길 에이전트에 붙은 플러그인이 선언한 로그인 사이트와 같은 카드를 맡기기 전에 닫는다")
    void delegatingClosesByBoundPluginSite() {
        ConnectorAction action = card(ControlPlaneActions.CONNECTOR_ID, execution(100L, null), "T1");
        when(logins.site(browser(USER), action.publicId())).thenReturn(Optional.of("naver.com"));
        Agent shopper = mock(Agent.class);
        when(shopper.id()).thenReturn(3L);
        when(agents.findByCode("shopper")).thenReturn(Optional.of(shopper));
        ConnectorConnection connection = mock(ConnectorConnection.class);
        when(connection.connectorId()).thenReturn("naver-shopping");
        ConnectorBinding binding = mock(ConnectorBinding.class);
        when(binding.connection()).thenReturn(connection);
        when(bindings.findByAgentId(3L)).thenReturn(List.of(binding));
        pluginDeclares("naver-shopping", NAVER_LOGIN);

        moved.delegating(later, List.of("shopper"));

        verify(closer).close(action, false, HandoffOutcome.MOVED_ON);
    }


    @Test
    @DisplayName("다른 사이트, 같은 turn 트리, 아직 도는 트리, 하위 작업의 카드는 닫지 않는다")
    void keepsOtherCards() {
        AgentExecution origin = execution(100L, null);
        ConnectorAction action = card(ControlPlaneActions.CONNECTOR_ID, origin, "T1");
        when(logins.site(browser(USER), action.publicId())).thenReturn(Optional.of("naver.com"));

        moved.siteUsed(later, "https://www.example.com/");
        moved.siteUsed(execution(100L, null), "https://www.naver.com/");
        when(executions.existsRunningInTree(USER, 100L)).thenReturn(true);
        moved.siteUsed(later, "https://www.naver.com/");
        when(executions.existsRunningInTree(USER, 100L)).thenReturn(false);
        when(origin.subtaskId()).thenReturn(9L);
        moved.siteUsed(later, "https://www.naver.com/");

        verify(closer, never()).close(any(), anyBoolean(), any());
        verify(turns, never()).refresh(anyLong());
    }


    @Test
    @DisplayName("승인한 주문서 채우기가 로그인에서 멈춘 줄은 닫으면 「다 했어요」 없이 승인이 이어 가므로 같은 사이트여도 닫지 않는다")
    void keepsWaitingApproval() {
        ConnectorAction action = card("naver-shopping", execution(100L, null), "T1");
        pluginDeclares("naver-shopping", NAVER_LOGIN);
        when(action.status()).thenReturn(ActionStatus.WAITING);

        moved.siteUsed(later, "https://www.naver.com/");
        moved.tabUsed(later, "T1");

        verify(closer, never()).close(any(), anyBoolean(), any());
    }


    @Test
    @DisplayName("뒤 turn 이 앞 카드가 남긴 탭을 다시 쓰면 사이트를 읽지 않고 탭 번호로 그 카드를 닫는다")
    void closesByLeftTab() {
        ConnectorAction action = card(ControlPlaneActions.CONNECTOR_ID, execution(100L, null), "T1");

        moved.tabUsed(later, "T2");
        verify(closer, never()).close(any(), anyBoolean(), any());

        moved.tabUsed(later, "T1");

        verify(closer).close(action, false, HandoffOutcome.MOVED_ON);
        verify(turns).refresh(USER);
        verify(tabs, never()).url(any(), any(), any());
    }


    @Test
    @DisplayName("플러그인이 낸 로그인 카드에는 선언한 로그인 주소의 사이트를 적고, 선언이 없으면 넘긴 탭의 주소에서 읽어 적는다")
    void notesPluginCardSite() {
        ConnectorAction declared = card("naver-shopping", execution(100L, null), "T1");
        pluginDeclares("naver-shopping", NAVER_LOGIN);
        moved.noteSite(declared, "T1");
        verify(closer).noteLoginSite(declared, "naver.com");
        verify(tabs, never()).url(any(), any(), any());

        ConnectorAction undeclared = card("sample-shopping", execution(101L, null), "T2");
        when(tabs.url(browser(USER), "T2", undeclared.handoff().at())).thenReturn(Optional.of("https://login.example.org/start"));
        moved.noteSite(undeclared, "T2");
        verify(closer).noteLoginSite(undeclared, "example.org");
    }


    @Test
    @DisplayName("사이트를 알 수 없거나 읽다가 실패하면 적지 않고 카드는 그대로 뜬다")
    void leavesUnknownSiteEmpty() {
        ConnectorAction action = card("sample-shopping", execution(100L, null), "T1");
        moved.noteSite(action, null);
        when(tabs.url(any(), any(), any())).thenThrow(new IllegalStateException("cdp down"));
        moved.noteSite(action, "T1");

        verify(closer, never()).noteLoginSite(any(), any());
    }


    @Test
    @DisplayName("닫다가 실패해도 부르는 도구로 예외를 내지 않는다")
    void neverThrows() {
        when(handoffs.findOpen(CONVERSATION, USER)).thenThrow(new IllegalStateException("db down"));

        moved.siteUsed(later, "https://www.naver.com/");
        moved.delegating(later, List.of("shopper"));
    }
}
