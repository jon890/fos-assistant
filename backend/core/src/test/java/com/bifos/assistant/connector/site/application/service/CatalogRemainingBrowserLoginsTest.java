package com.bifos.assistant.connector.site.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.application.UserBrowserService;
import com.bifos.assistant.browser.application.dto.UserBrowserSnapshot;
import com.bifos.assistant.browser.login.application.LoginSiteDisplays;
import com.bifos.assistant.browser.login.application.SavedLogins;
import com.bifos.assistant.connector.connection.application.ConnectorCatalogCache;
import com.bifos.assistant.connector.connection.application.dto.RemainingBrowserLogin;
import com.bifos.assistant.hermes.domain.ConnectorAppearance;
import com.bifos.assistant.hermes.domain.ConnectorManifest;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 해제한 연결의 사이트에 로그인이 남았는지를 저장한 로그인과 브라우저의 유무로 가른다. */
class CatalogRemainingBrowserLoginsTest {

    private static final CurrentUser OWNER = new CurrentUser(7L, "dad@example.com", "아빠", 1L, UserRole.MEMBER);
    private static final String DEMO = "demo";
    private final ConnectorCatalogCache catalog = mock(ConnectorCatalogCache.class);
    private final SavedLogins savedLogins = mock(SavedLogins.class);
    private final LoginSiteDisplays displays = mock(LoginSiteDisplays.class);
    private final UserBrowserService browsers = mock(UserBrowserService.class);
    private final CatalogRemainingBrowserLogins logins = new CatalogRemainingBrowserLogins(catalog, savedLogins, displays, browsers);


    @BeforeEach
    void setUp() {
        declare(List.of("mail.example.com"), "https://www.example.org/start", "service");
        when(browsers.get(7L)).thenReturn(Optional.empty());
        when(browsers.enabled()).thenReturn(true);
    }


    @Test
    @DisplayName("맡는 사이트나 서비스 링크의 등록 도메인에 저장한 로그인이 있으면 목록에 보이는 이름으로 남았다고 답하고 지우지 않는다")
    void savedLoginRemains() {
        saved("example.com", "메일");
        saved("example.org", "서비스");

        assertThat(logins.of(OWNER, DEMO)).isEqualTo(RemainingBrowserLogin.remains(List.of("메일", "서비스"), true));
        verify(savedLogins, never()).delete(anyLong(), anyString());
    }


    @Test
    @DisplayName("다른 사이트의 저장한 로그인만 있고 브라우저가 없으면 남지 않았다고 답한다")
    void noneWithoutSavedLoginAndBrowser() {
        saved("other.example.net", "다른 곳");

        assertThat(logins.of(OWNER, DEMO)).isEqualTo(RemainingBrowserLogin.none(true));
    }


    @Test
    @DisplayName("저장한 로그인은 없어도 비서 브라우저가 있으면 로그인이 남았는지 모른다고 답한다")
    void unknownWithBrowser() {
        when(browsers.get(7L)).thenReturn(Optional.of(mock(UserBrowserSnapshot.class)));

        assertThat(logins.of(OWNER, DEMO)).isEqualTo(RemainingBrowserLogin.unknown(true));
    }


    @Test
    @DisplayName("사이트를 선언하지 않았거나 링크가 소스 저장소이거나 카탈로그에서 빠진 플러그인은 모른다고 답한다")
    void unknownWithoutSites() {
        saved("example.org", "소스 저장소");
        declare(List.of(), "https://example.org/me/plugin", "project");
        assertThat(logins.of(OWNER, DEMO)).isEqualTo(RemainingBrowserLogin.unknown(true));

        declare(List.of(), null, "service");
        assertThat(logins.of(OWNER, DEMO)).isEqualTo(RemainingBrowserLogin.unknown(true));

        when(catalog.find(DEMO)).thenReturn(Optional.empty());
        assertThat(logins.of(OWNER, DEMO)).isEqualTo(RemainingBrowserLogin.unknown(true));
    }


    @Test
    @DisplayName("카탈로그를 읽지 못하면 예외를 내지 않고 모른다고 답해 끝난 해제를 실패로 만들지 않는다")
    void unknownWhenCatalogFails() {
        when(catalog.find(DEMO)).thenThrow(new IllegalStateException("down"));

        assertThat(logins.of(OWNER, DEMO)).isEqualTo(RemainingBrowserLogin.unknown(true));
    }


    @Test
    @DisplayName("브라우저 기능이 꺼져 있으면 판정은 그대로 두고 꺼졌다고 함께 알린다")
    void tellsBrowserDisabled() {
        when(browsers.enabled()).thenReturn(false);
        when(browsers.get(7L)).thenReturn(Optional.of(mock(UserBrowserSnapshot.class)));

        assertThat(logins.of(OWNER, DEMO)).isEqualTo(RemainingBrowserLogin.unknown(false));
    }


    private void declare(List<String> ownedSites, String link, String linkKind) {
        ConnectorManifest manifest = mock(ConnectorManifest.class);
        when(manifest.ownedSites()).thenReturn(ownedSites);
        when(manifest.appearance()).thenReturn(new ConnectorAppearance(null, link, null, linkKind));
        when(catalog.find(DEMO)).thenReturn(Optional.of(manifest));
    }


    private void saved(String site, String name) {
        when(savedLogins.listed(7L, site)).thenReturn(true);
        when(displays.name(7L, site)).thenReturn(name);
    }
}
