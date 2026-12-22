package com.bifos.assistant.connector.action.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.login.application.BrowserLogins;
import com.bifos.assistant.browser.login.application.LoginSiteDisplays;
import com.bifos.assistant.browser.login.application.dto.LoginSiteDisplay;
import com.bifos.assistant.browser.login.application.dto.LoginCardState;
import com.bifos.assistant.browser.login.application.dto.LoginCardState.Provider;
import com.bifos.assistant.browser.login.domain.type.LoginStep;
import com.bifos.assistant.connector.action.domain.ActionHandoff;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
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
    private final BrowserLogins logins = mock(BrowserLogins.class);
    private final ConnectorActionRepository rows = mock(ConnectorActionRepository.class);
    private final LoginSiteDisplays current = mock(LoginSiteDisplays.class);
    private final TransactionTemplate transactions = mock(TransactionTemplate.class);
    private final AtomicReference<String> stored = new AtomicReference<>();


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

        var provider = new Provider(PROVIDER, "기존 제공자 이름", "기존 단추");
        LoginCardState account = service.decorate(OWNER, CARD, card(provider));
        assertThat(account.provider().site()).isEqualTo(PROVIDER);
        assertThat(account.provider().siteName()).isEqualTo("제공자 이름");

        LoginCardState returned = service.decorate(OWNER, CARD, card(null));
        assertThat(returned.siteName()).isEqualTo("원래 이름");
        assertThat(returned.faviconDataUri()).isEqualTo("data:image/png;base64,AA==");
    }


    @Test
    @DisplayName("등록 도메인이 같아도 확인한 로그인 호스트를 벗어나면 저장된 이름과 그림을 보이지 않는다")
    void hidesSnapshotOnAnotherHost() {
        open();
        when(current.forSite(SITE, HOST)).thenReturn(new LoginSiteDisplay("확인한 이름", "data:image/png;base64,AA=="));
        when(current.name(SITE)).thenReturn(SITE);
        HandoffLoginDisplays service = service();
        assertThat(service.decorate(OWNER, CARD, card(null)).siteName()).isEqualTo("확인한 이름");

        when(logins.displayHost(OWNER, CARD, SITE, false)).thenReturn("other.example.com");
        var other = service.decorate(OWNER, CARD, card(null));
        assertThat(other.siteName()).isEqualTo(SITE);
        assertThat(other.faviconDataUri()).isNull();
    }


    private void open() {
        when(logins.displayHost(OWNER, CARD, SITE, false)).thenReturn(HOST);
        when(logins.displayHost(OWNER, CARD, PROVIDER, true)).thenReturn(PROVIDER_HOST);
        ConnectorAction action = mock(ConnectorAction.class);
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
        return new HandoffLoginDisplays(rows, current, transactions, logins, Clock.systemUTC());
    }


    private static LoginCardState card(Provider provider) {
        return new LoginCardState(SITE, SITE, LoginStep.CREDENTIALS, List.of("password"), null, "tab", null, List.of(), provider, null, null);
    }
}
