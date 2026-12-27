package com.bifos.assistant.connector.handoff.application;

import com.bifos.assistant.connector.action.application.port.YieldedLoginCards;
import com.bifos.assistant.connector.assistantlogin.application.service.LoginWorks;
import static com.bifos.assistant.testsupport.TestCardBrowserKeys.cardKeys;
import static com.bifos.assistant.browser.domain.BrowserKeys.browser;
import com.bifos.assistant.browser.application.BrowserLoginHold;
import com.bifos.assistant.browser.lock.application.BrowserHumanCharge;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.application.BrowserLeftTabs;
import com.bifos.assistant.browser.lock.application.BrowserTurns;
import com.bifos.assistant.browser.login.application.CardLoginFinish;
import com.bifos.assistant.connector.action.domain.ActionHandoff;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.ControlPlaneActions;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.connection.application.ConnectorCatalogCache;
import com.bifos.assistant.connector.handoff.application.port.ContinuedRoots;
import com.bifos.assistant.connector.handoff.infra.ConnectorHandoffRepository;
import com.bifos.assistant.hermes.domain.ConnectorManifest;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.context.ApplicationEventPublisher;

/** 플러그인이 낸 로그인 카드에 사이트를 적는지 본다(docs/features/browser/login-card-reopen/design.md 의 "카드의 사이트"). */
class HandoffLoginTurnsSiteTest {

    private static final Long USER = 7L;
    private static final String NAVER_LOGIN = "https://nid.naver.com/nidlogin.login";

    private final ConnectorHandoffRepository handoffs = mock(ConnectorHandoffRepository.class);
    private final CardLoginFinish finish = mock(CardLoginFinish.class);
    private final ConnectorHandoffs closer = mock(ConnectorHandoffs.class);
    private final BrowserLeftTabs tabs = mock(BrowserLeftTabs.class);
    private final ConnectorCatalogCache catalog = mock(ConnectorCatalogCache.class);
    private final HandoffLoginTurns turns = new HandoffLoginTurns(mock(AgentExecutionRepository.class), mock(BrowserTurns.class),
        handoffs, mock(ApplicationEventPublisher.class), mock(ContinuedRoots.class), mock(LoginWorks.class),
        Clock.systemUTC(), mock(BrowserHumanCharge.class), mock(BrowserLoginHold.class), closer, tabs, catalog, cardKeys(), finish, mock(YieldedLoginCards.class));


    private static ConnectorAction card(String connectorId, String tab) {
        ConnectorAction action = mock(ConnectorAction.class);
        when(action.publicId()).thenReturn(UUID.randomUUID());
        when(action.userId()).thenReturn(USER);
        when(action.connectorId()).thenReturn(connectorId);
        when(action.toolName()).thenReturn(ControlPlaneActions.BROWSER_LOGIN);
        when(action.handoff()).thenReturn(ActionHandoff.open(HandoffNeed.LOGIN, tab, Instant.parse("2026-12-07T05:19:04Z")));
        return action;
    }


    private void pluginDeclares(String connectorId, String loginUrl) {
        ConnectorManifest manifest = mock(ConnectorManifest.class);
        when(manifest.ownerBrowserLoginUrl()).thenReturn(loginUrl);
        when(catalog.find(connectorId)).thenReturn(Optional.of(manifest));
    }


    @Test
    @DisplayName("플러그인이 낸 로그인 카드에는 선언한 로그인 주소의 사이트를 적고, 선언이 없으면 넘긴 탭의 주소에서 읽어 적는다")
    void notesPluginCardSite() {
        ConnectorAction declared = card("naver-shopping", "T1");
        pluginDeclares("naver-shopping", NAVER_LOGIN);
        turns.noteSite(declared, "T1");
        verify(closer).noteLoginSite(declared, "naver.com");
        verify(tabs, never()).url(any(), any(), any());

        ConnectorAction undeclared = card("sample-shopping", "T2");
        when(tabs.url(browser(USER), "T2", undeclared.handoff().at())).thenReturn(Optional.of("https://login.example.org/start"));
        turns.noteSite(undeclared, "T2");
        verify(closer).noteLoginSite(undeclared, "example.org");
    }


    @Test
    @DisplayName("사이트를 알 수 없거나 읽다가 실패하면 적지 않고 카드는 그대로 뜬다")
    void leavesUnknownSiteEmpty() {
        ConnectorAction action = card("sample-shopping", "T1");
        turns.noteSite(action, null);
        when(tabs.url(any(), any(), any())).thenThrow(new IllegalStateException("cdp down"));
        turns.noteSite(action, "T1");

        verify(closer, never()).noteLoginSite(any(), any());
    }


    @ParameterizedTest
    @CsvSource(nullValues = "-", value = {
        "coupang.com, coupang.com, true",
        "wanted.jobs, wanted.co.kr, true",
        "coupang.com, example.org, false",
        "coupang.com, -, false",
        "-, coupang.com, false"
    })
    @DisplayName("확인한 로그인이 카드의 사이트이거나 그 사이트의 서비스 도메인일 때만 성공을 적고, 다른 사이트이거나 어느 쪽이든 모르면 적지 않는다")
    void recordsOnlyLoginOfCardSite(String cardSite, String loggedIn, boolean recorded) {
        ConnectorAction action = card("sample-shopping", "T1");
        when(action.loginSite()).thenReturn(cardSite);
        when(finish.doneSite(browser(USER), action.publicId())).thenReturn(Optional.ofNullable(loggedIn));

        assertThat(turns.onCardSite(action)).isEqualTo(recorded);
        turns.confirmed(action);

        verify(handoffs, times(recorded ? 1 : 0)).confirmLogin(action.publicId(), USER);
    }
}
