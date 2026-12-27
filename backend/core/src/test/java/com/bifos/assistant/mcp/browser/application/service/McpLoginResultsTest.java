package com.bifos.assistant.mcp.browser.application.service;

import com.bifos.assistant.mcp.browser.application.BriefingBrowserScope;
import com.bifos.assistant.mcp.browser.application.support.LoginTrail;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.domain.CdpTarget;
import com.bifos.assistant.browser.login.application.SavedLogins;
import com.bifos.assistant.browser.login.application.service.SavedValueFills;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.browser.application.port.EarlierLoginCards;
import com.bifos.assistant.mcp.browser.application.port.LoginProgress;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.OptimisticLockingFailureException;

@DisplayName("비서가 알린 로그인 결과를 값을 넣은 사이트에 적기")
class McpLoginResultsTest {

    private static final long USER = 7L;
    private static final String WORK = "work-1";
    private static final String SHOP = "https://www.shop.example.com/mypage";
    private static final String PROVIDER = "https://accounts.provider.example.org/login";
    private static final String OTHER = "https://other.example.net/home";
    private static final String SHOP_SITE = "example.com";
    private static final String PROVIDER_SITE = "example.org";
    private static final String OTHER_SITE = "example.net";

    private final SavedValueFills fills = mock(SavedValueFills.class);
    private final LoginProgress progress = mock(LoginProgress.class);
    private final BrowserTabControl tabs = mock(BrowserTabControl.class);
    private final McpCaller caller = mock(McpCaller.class, RETURNS_DEEP_STUBS);
    private final McpLoginResults results = new McpLoginResults(fills, mock(SavedLogins.class), progress, tabs, mock(BriefingBrowserScope.class), new LoginTrail(), mock(EarlierLoginCards.class));


    @BeforeEach
    void work() {
        when(caller.user().id()).thenReturn(USER);
        when(progress.workOf(any())).thenReturn(Optional.of(WORK));
    }


    private void on(String url) {
        when(tabs.current(any())).thenReturn(Optional.of(new CdpTarget("TAB", "", url, null)));
    }


    @Test
    @DisplayName("쇼핑몰에서 연 제공자 창에 값을 넣고 쇼핑몰로 돌아와 로그인된 화면을 읽으면, 제공자에 저장한 값도 확인됨으로 바뀐다")
    void providerFillIsConfirmedOnFirstSite() {
        when(fills.signedIn(USER, WORK, PROVIDER_SITE)).thenReturn(true);
        results.opened(caller, SHOP);
        results.hint(caller, SHOP);
        results.hint(caller, PROVIDER);
        results.filled(caller, PROVIDER);
        results.hint(caller, SHOP);
        on(SHOP);

        results.report(caller, "signed_in");

        verify(fills).signedIn(USER, WORK, PROVIDER_SITE);
        verify(fills).signedIn(USER, WORK, SHOP_SITE);
        verify(progress).signedIn(any(), any(), eq("TAB"), eq(SHOP_SITE), eq(true));
        assertThat(results.notice(caller)).isEmpty();
    }


    @Test
    @DisplayName("로그인한 뒤 처음 보는 다른 도메인으로 옮겨 가도, 값을 넣은 사이트의 성공으로 적는다")
    void movedToAnotherDomainAfterLogin() {
        when(fills.signedIn(USER, WORK, PROVIDER_SITE)).thenReturn(true);
        results.opened(caller, PROVIDER);
        results.filled(caller, PROVIDER);
        results.hint(caller, OTHER);
        on(OTHER);

        results.report(caller, "signed_in");

        verify(fills).signedIn(USER, WORK, PROVIDER_SITE);
        assertThat(results.notice(caller)).isEmpty();
    }


    @Test
    @DisplayName("값을 넣은 뒤 상관없는 사이트의 주소를 새로 열어 이미 로그인된 화면을 읽었으면, 앞 사이트의 값을 확인됨으로 적지 않는다")
    void unrelatedOpenDoesNotConfirm() {
        results.opened(caller, PROVIDER);
        results.filled(caller, PROVIDER);
        results.opened(caller, OTHER);
        results.hint(caller, OTHER);
        on(OTHER);

        results.report(caller, "signed_in");

        verify(fills).signedIn(USER, WORK, OTHER_SITE);
        verify(fills, never()).signedIn(USER, WORK, PROVIDER_SITE);
        verify(progress).signedIn(any(), any(), eq("TAB"), eq(OTHER_SITE), eq(false));
    }


    @Test
    @DisplayName("쇼핑몰의 링크로 간 다른 사이트에 값을 넣고 결과를 모른 채 쇼핑몰 주소를 다시 열었으면, 쇼핑몰이 로그인돼 있어도 넣은 값을 확인됨으로 적지 않고, 그 로그인을 기다리던 곳에는 한 번 알린다")
    void reopenedFirstSiteDoesNotConfirm() {
        results.opened(caller, SHOP);
        results.hint(caller, SHOP);
        results.hint(caller, PROVIDER);
        results.filled(caller, PROVIDER);
        results.opened(caller, SHOP);
        results.hint(caller, SHOP);
        on(SHOP);

        results.report(caller, "signed_in");

        verify(fills, never()).signedIn(USER, WORK, PROVIDER_SITE);
        verify(progress).signedIn(any(), any(), eq("TAB"), eq(SHOP_SITE), eq(true));

        results.report(caller, "signed_in");

        verify(progress).signedIn(any(), any(), eq("TAB"), eq(SHOP_SITE), eq(false));
    }


    @Test
    @DisplayName("틀렸다는 결과는 그 글이 보인 화면의 사이트에만 적고, 제공자에 넣은 값까지 틀렸다고 적지 않는다")
    void rejectedOnlyOnScreenSite() {
        results.opened(caller, SHOP);
        results.filled(caller, PROVIDER);
        on(SHOP);

        results.report(caller, "rejected");

        verify(fills).rejected(USER, WORK, SHOP_SITE);
        verify(fills, never()).rejected(USER, WORK, PROVIDER_SITE);
    }


    @Test
    @DisplayName("이 일이 값을 넣은 기록이 없는데 결과를 알리면, 적지 않았다고 다음에 읽는 화면에서 비서에게 한 번 알린다")
    void missingRecordIsTold() {
        on(SHOP);

        results.report(caller, "rejected");

        assertThat(results.notice(caller)).get().asString().contains("기록이 없어", "적지 않았다");
        assertThat(results.notice(caller)).isEmpty();
    }


    @Test
    @DisplayName("다른 요청과 겹쳐 결과를 적지 못하면 한 번 더 적고, 그래도 안 되면 다시 알려 달라고 한다")
    void conflictIsRetriedOnce() {
        on(SHOP);
        when(fills.rejected(USER, WORK, SHOP_SITE)).thenThrow(new OptimisticLockingFailureException("겹침")).thenReturn(true)
            .thenThrow(new OptimisticLockingFailureException("겹침"));

        results.report(caller, "rejected");

        assertThat(results.notice(caller)).isEmpty();
        verify(fills, times(2)).rejected(anyLong(), anyString(), anyString());

        results.report(caller, "rejected");

        assertThat(results.notice(caller)).get().asString().contains("한 번 더 알린다");
    }
}
