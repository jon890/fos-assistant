package com.bifos.assistant.connector.action.application;

import static com.bifos.assistant.testsupport.TestCardBrowserKeys.cardKeys;
import static com.bifos.assistant.browser.domain.BrowserKeys.browser;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.application.BrowserLeftTabs;
import com.bifos.assistant.browser.login.application.BrowserLogins;
import com.bifos.assistant.browser.login.application.LoginSiteDisplays;
import com.bifos.assistant.browser.login.application.dto.LoginSiteDisplay;
import com.bifos.assistant.browser.login.application.dto.LoginCardState;
import com.bifos.assistant.browser.login.application.dto.LoginCardState.Provider;
import com.bifos.assistant.browser.login.domain.type.LoginStep;
import com.bifos.assistant.connector.action.domain.ActionHandoff;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.ControlPlaneActions;
import com.bifos.assistant.connector.action.domain.ServiceConnectArgs;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

class HandoffLoginDisplaysTest {
    private static final Long OWNER = 12L;
    private static final Long ROW = 34L;
    private static final UUID CARD = UUID.randomUUID();
    private static final Instant OPENED = Instant.parse("2026-12-15T00:00:00Z");
    private static final String SITE = "example.com";
    private static final String PROVIDER = "example.org";
    private static final String HOST = "id.example.com";
    private static final String PROVIDER_HOST = "id.example.org";
    private static final String ICON = "data:image/png;base64,AA==";
    private final BrowserLogins logins = mock(BrowserLogins.class);
    private final ConnectorActionRepository rows = mock(ConnectorActionRepository.class);
    private final LoginSiteDisplays current = mock(LoginSiteDisplays.class);
    private final TransactionTemplate transactions = mock(TransactionTemplate.class);
    private final BrowserLeftTabs tabs = mock(BrowserLeftTabs.class);
    private final AtomicReference<String> stored = new AtomicReference<>();
    private ConnectorAction action;


    @Test
    @DisplayName("첫 카드에 공개 표시가 없어도 그 선택을 기록하고 재시작 뒤 늦게 받은 공용 표시로 바꾸지 않는다")
    void preservesEmptyFaviconAcrossRestart() {
        open();
        when(current.forSite(SITE, HOST)).thenReturn(new LoginSiteDisplay(SITE, null));
        assertThat(service().decorate(OWNER, CARD, card(null)).faviconDataUri()).isNull();

        when(current.forSite(SITE, HOST)).thenReturn(new LoginSiteDisplay("새 공개 이름", "data:image/png;base64,AA=="));
        LoginCardState restored = service().decorate(OWNER, CARD, card(null));

        assertThat(stored.get()).isNotBlank();
        assertThat(restored.siteName()).isEqualTo(SITE);
        assertThat(restored.faviconDataUri()).isNull();
    }


    @Test
    @DisplayName("간편 로그인 제공자로 넘어갔다 돌아오면 원래 카드에서 처음 고른 표시가 돌아온다")
    void returnsToOriginalDisplayFromProvider() {
        open();
        when(current.forSite(SITE, HOST)).thenReturn(new LoginSiteDisplay("원래 이름", "data:image/png;base64,AA=="));
        when(current.forSite(PROVIDER, PROVIDER_HOST)).thenReturn(new LoginSiteDisplay("제공자 이름", null));
        HandoffLoginDisplays service = service();
        service.decorate(OWNER, CARD, card(null));

        var provider = new Provider(PROVIDER, "기존 제공자 이름", "기존 단추").withConfirmSite(true);
        LoginCardState account = service.decorate(OWNER, CARD, card(provider));
        assertThat(account.provider().confirmSite()).as("실제 도메인을 보이라는 표시를 지우지 않는다").isTrue();
        assertThat(account.provider().site()).isEqualTo(PROVIDER);
        assertThat(account.provider().siteName()).isEqualTo("기존 제공자 이름");
        assertThat(account.provider().publicSiteName()).isEqualTo("제공자 이름");

        LoginCardState returned = service.decorate(OWNER, CARD, card(null));
        assertThat(returned.siteName()).isEqualTo(SITE);
        assertThat(returned.publicSiteName()).isEqualTo("원래 이름");
        assertThat(returned.faviconDataUri()).isEqualTo("data:image/png;base64,AA==");
    }


    @Test
    @DisplayName("등록 도메인이 같아도 확인한 로그인 호스트를 벗어나면 저장된 이름과 그림을 보이지 않는다")
    void hidesSnapshotOnAnotherHost() {
        open();
        when(current.forSite(SITE, HOST)).thenReturn(new LoginSiteDisplay("확인한 이름", ICON));
        when(current.name(SITE, "other.example.com")).thenReturn(SITE);
        HandoffLoginDisplays service = service();
        LoginCardState confirmed = service.decorate(OWNER, CARD, card(null));
        assertThat(confirmed.siteName()).isEqualTo(SITE);
        assertThat(confirmed.publicSiteName()).isEqualTo("확인한 이름");

        when(logins.displayHost(OWNER, CARD, SITE, false)).thenReturn("other.example.com");
        var other = service.decorate(OWNER, CARD, card(null));
        assertThat(other.siteName()).isEqualTo(SITE);
        assertThat(other.faviconDataUri()).isNull();
    }


    @Test
    @DisplayName("로그인 탭이 다른 사이트로 옮겨 가 값을 넣지 않은 카드에는 원래 사이트의 공개 이름과 그림을 붙이지 않고, 원래 사이트로 돌아오면 다시 붙인다")
    void movedAwayCardNeverShowsOriginalDisplay() {
        open();
        String moved = "other-login.com";
        when(current.forSite(SITE, HOST)).thenReturn(new LoginSiteDisplay("원래 이름", ICON));
        when(current.forSite(moved, null)).thenReturn(new LoginSiteDisplay(moved, null));
        when(tabs.url(browser(OWNER), "tab", OPENED)).thenReturn(Optional.of("https://" + HOST + "/login"));
        HandoffLoginDisplays service = service();
        assertThat(service.decorate(OWNER, CARD, card(null)).publicSiteName()).isEqualTo("원래 이름");

        LoginCardState away = service.decorate(OWNER, CARD, new LoginCardState(moved, moved, LoginStep.UNKNOWN, List.of(), null, "tab")
            .withRefusedReason(LoginCardState.RefusedReason.SITE_CHANGED, moved));

        assertThat(away.site()).isEqualTo(moved);
        assertThat(away.siteName()).isEqualTo(moved);
        assertThat(away.publicSiteName()).isNull();
        assertThat(away.faviconDataUri()).isNull();
        assertThat(away.refusedReason()).isEqualTo("site_changed");
        assertThat(away.refusedSite()).isEqualTo(moved);
        LoginCardState back = service.decorate(OWNER, CARD, card(null));
        assertThat(back.publicSiteName()).isEqualTo("원래 이름");
        assertThat(back.faviconDataUri()).isEqualTo(ICON);
    }


    @Test
    @DisplayName("전용 탭이 없는 첫 카드는 인자의 로그인 호스트로 공개 이름과 그림을 보이고, 같은 호스트로 제출한 뒤와 재시작 뒤에도 그 표시를 유지한다")
    void firstCardWithoutDedicatedTabKeepsArgHostDisplay() {
        open();
        when(logins.displayHost(OWNER, CARD, SITE, false)).thenReturn(null);
        when(action.connectorId()).thenReturn(ControlPlaneActions.CONNECTOR_ID);
        when(action.toolName()).thenReturn(ControlPlaneActions.BROWSER_LOGIN);
        when(action.hermesTool()).thenReturn(ControlPlaneActions.hermesTool(ControlPlaneActions.BROWSER_LOGIN));
        when(action.argsJson()).thenReturn(new ServiceConnectArgs(SITE, true).withLoginHost(HOST).json());
        when(current.forSite(SITE, HOST)).thenReturn(new LoginSiteDisplay("공개 이름", ICON));

        HandoffLoginDisplays first = service();
        LoginCardState opened = first.decorate(OWNER, CARD, card(null));
        assertThat(opened.siteName()).isEqualTo(SITE);
        assertThat(opened.publicSiteName()).isEqualTo("공개 이름");
        assertThat(opened.faviconDataUri()).isEqualTo(ICON);
        verify(tabs, never()).url(any(), any(), any());

        when(logins.displayHost(OWNER, CARD, SITE, false)).thenReturn(HOST);
        LoginCardState submitted = first.decorate(OWNER, CARD, card(null));
        assertThat(submitted.siteName()).isEqualTo(SITE);
        assertThat(submitted.publicSiteName()).isEqualTo("공개 이름");
        assertThat(submitted.faviconDataUri()).isEqualTo(ICON);

        when(logins.displayHost(OWNER, CARD, SITE, false)).thenReturn(null);
        when(current.forSite(SITE, HOST)).thenReturn(new LoginSiteDisplay("늦은 이름", "data:image/png;base64,BB=="));
        LoginCardState restarted = service().decorate(OWNER, CARD, card(null));
        assertThat(restarted.siteName()).isEqualTo(SITE);
        assertThat(restarted.publicSiteName()).isEqualTo("공개 이름");
        assertThat(restarted.faviconDataUri()).isEqualTo(ICON);
    }


    @Test
    @DisplayName("전용 탭과 인자 호스트가 없으면 첫 표시는 멈춘 탭 주소에서 고른 공개 이름과 그림을 쓴다")
    void firstCardUsesStuckTabWhenScreenHostMissing() {
        open();
        when(logins.displayHost(OWNER, CARD, SITE, false)).thenReturn(null);
        when(tabs.url(browser(OWNER), "tab", OPENED)).thenReturn(Optional.of("https://id.example.com/login"));
        when(current.forSite(SITE, HOST)).thenReturn(new LoginSiteDisplay("탭 이름", ICON));

        LoginCardState shown = service().decorate(OWNER, CARD, card(null));

        assertThat(shown.siteName()).isEqualTo(SITE);
        assertThat(shown.publicSiteName()).isEqualTo("탭 이름");
        assertThat(shown.faviconDataUri()).isEqualTo(ICON);
    }


    @Test
    @DisplayName("판단 중인 첫 카드는 그림이 없고 확인이 진행 중이 아니면 빈 표시를 카드에 고정하지 않는다")
    void judgingCardWithoutIconDoesNotRemember() {
        open();
        when(current.forSite(SITE, HOST)).thenReturn(new LoginSiteDisplay("이름표", null));
        when(logins.displayPending(HOST)).thenReturn(false);

        LoginCardState shown = service().decorate(OWNER, CARD, card(null, LoginStep.JUDGING));

        assertThat(shown.siteName()).isEqualTo(SITE);
        assertThat(shown.publicSiteName()).isEqualTo("이름표");
        assertThat(shown.faviconDataUri()).isNull();
        assertThat(stored.get()).isNull();
        verify(rows, never()).rememberLoginSiteDisplay(any(), any(), any(), any(), any(), any());
    }


    @Test
    @DisplayName("판단 중이라도 확인한 그림이 있으면 그 표시를 카드에 남긴다")
    void judgingCardWithIconRemembers() {
        open();
        when(current.forSite(SITE, HOST)).thenReturn(new LoginSiteDisplay("공개 이름", ICON));

        LoginCardState shown = service().decorate(OWNER, CARD, card(null, LoginStep.JUDGING));

        assertThat(shown.siteName()).isEqualTo(SITE);
        assertThat(shown.publicSiteName()).isEqualTo("공개 이름");
        assertThat(shown.faviconDataUri()).isEqualTo(ICON);
        assertThat(stored.get()).contains("공개 이름");
    }


    @Test
    @DisplayName("판단 중이고 그림이 없어도 확인이 750ms 안에 끝나지 않으면 그 시점의 표시를 남긴다")
    void judgingCardRecordsWhenReadStillRunning() {
        open();
        when(current.forSite(SITE, HOST)).thenReturn(new LoginSiteDisplay("이름표", null));
        when(logins.displayPending(HOST)).thenReturn(true);

        service().decorate(OWNER, CARD, card(null, LoginStep.JUDGING));

        assertThat(stored.get()).contains("이름표");
    }


    @Test
    @DisplayName("카드가 있는 자리의 이름은 첫 표시, 카드 호스트, 저장한 로그인 호스트 순으로 고른다")
    void namePrefersFirstDisplayThenCardHostThenSavedHost() {
        open();
        when(current.forSite(SITE, HOST)).thenReturn(new LoginSiteDisplay("첫 이름", ICON));
        when(current.name(SITE, HOST)).thenReturn("호스트 이름");
        when(current.name(OWNER, SITE)).thenReturn("저장 이름");
        service().decorate(OWNER, CARD, card(null));

        assertThat(service().name(action, SITE)).isEqualTo("첫 이름");

        when(logins.displayHost(OWNER, CARD, SITE, false)).thenReturn("shop.example.com");
        when(current.name(SITE, "shop.example.com")).thenReturn("다른 호스트");
        assertThat(service().name(action, SITE)).isEqualTo("다른 호스트");

        when(action.loginSiteDisplay()).thenReturn(null);
        when(logins.displayHost(OWNER, CARD, SITE, false)).thenReturn(null);
        assertThat(service().name(action, SITE)).isEqualTo("저장 이름");
        assertThat(service().name(action, SITE, HOST)).isEqualTo("호스트 이름");
    }


    private void open() {
        when(logins.withSaving(eq(OWNER), eq(CARD), any())).thenAnswer(call -> call.getArgument(2));
        when(logins.displayHost(OWNER, CARD, SITE, false)).thenReturn(HOST);
        when(logins.displayHost(OWNER, CARD, PROVIDER, true)).thenReturn(PROVIDER_HOST);
        action = mock(ConnectorAction.class);
        when(action.id()).thenReturn(ROW);
        when(action.userId()).thenReturn(OWNER);
        when(action.publicId()).thenReturn(CARD);
        when(action.handoff()).thenReturn(ActionHandoff.open(HandoffNeed.LOGIN, "tab", OPENED));
        when(action.loginSiteDisplay()).thenAnswer(call -> stored.get());
        when(rows.findByPublicId(CARD)).thenReturn(Optional.of(action));
        when(transactions.execute(any())).thenAnswer(call -> call.<TransactionCallback<Integer>>getArgument(0).doInTransaction(null));
        when(rows.rememberLoginSiteDisplay(eq(ROW), eq(OWNER), eq(HandoffNeed.LOGIN), eq(OPENED), any(), anyString()))
            .thenAnswer(call -> {
                stored.set(call.getArgument(5));
                return 1;
            });
    }


    private HandoffLoginDisplays service() {
        return new HandoffLoginDisplays(rows, current, transactions, logins, Clock.systemUTC(), tabs, cardKeys());
    }


    private static LoginCardState card(Provider provider) {
        return card(provider, LoginStep.CREDENTIALS);
    }


    private static LoginCardState card(Provider provider, LoginStep step) {
        return new LoginCardState(SITE, SITE, step, List.of("password"), null, "tab", null, List.of(), provider, null, null);
    }
}
