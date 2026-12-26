package com.bifos.assistant.connector.site.application;

import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.connector.site.config.OwnServiceProperties;
import com.bifos.assistant.browser.domain.OwnedSite;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.connector.connection.application.ConnectorCatalogCache;
import com.bifos.assistant.connector.connection.domain.ConnectorConnection;
import com.bifos.assistant.connector.connection.domain.type.ConnectionStatus;
import com.bifos.assistant.connector.connection.infra.ConnectorConnectionRepository;
import com.bifos.assistant.hermes.domain.ConnectorManifest;
import com.bifos.assistant.mcp.application.dto.SiteOwner;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 카탈로그의 맡는 사이트로 주소를 맡는 플러그인을 찾는다(docs/features/connectors/chat-service-connection/design.md 의 「PR2 맡는 사이트」). */
class CatalogSiteOwnersTest {

    private static final CurrentUser OWNER = new CurrentUser(7L, "dad@example.com", "아빠", 1L, UserRole.MEMBER);
    private final ConnectorCatalogCache catalog = mock(ConnectorCatalogCache.class);
    private final ConnectorConnectionRepository connections = mock(ConnectorConnectionRepository.class);
    private final CatalogSiteOwners owners = new CatalogSiteOwners(catalog, connections,
        LiveProperties.fixed(OwnServiceProperties.class, new OwnServiceProperties(List.of(" ", "assistant.example"))));


    @BeforeEach
    void setUp() {
        ConnectorManifest gmail = mock(ConnectorManifest.class);
        when(gmail.id()).thenReturn("gmail");
        when(gmail.title()).thenReturn("Gmail");
        when(gmail.ownedSites()).thenReturn(List.of("mail.google.com"));
        ConnectorManifest blog = mock(ConnectorManifest.class);
        when(blog.ownedSites()).thenReturn(List.of());
        when(catalog.manifests()).thenReturn(List.of(blog, gmail));
        when(connections.findByUserIdAndConnectorId(eq(7L), anyString())).thenReturn(Optional.empty());
    }


    @Test
    @DisplayName("적은 호스트와 그 아래 호스트만 맡고, 위 도메인과 다른 호스트는 맡지 않는다")
    void ownsHostAndSubdomains() {
        assertThat(owners.owner(OWNER, "https://mail.google.com/mail/u/0/")).map(SiteOwner::connectorId).contains("gmail");
        assertThat(owners.owner(OWNER, "https://x.mail.google.com/")).map(SiteOwner::connectorId).contains("gmail");
        assertThat(owners.owner(OWNER, "https://google.com/")).isEmpty();
        assertThat(owners.owner(OWNER, "https://calendar.google.com/")).isEmpty();
        assertThat(owners.owner(OWNER, "https://mail.google.com.evil.example/")).isEmpty();
    }


    @Test
    @DisplayName("서비스에 보낼 목록은 이 서비스의 화면이 먼저이고 그 뒤는 카탈로그 순서다")
    void listsOwnedSitesInCatalogOrder() {
        assertThat(owners.sites()).containsExactly(new OwnedSite("assistant.example", SiteOwner.OWN_SERVICE), new OwnedSite("mail.google.com", "gmail"));
    }


    @Test
    @DisplayName("이 서비스의 화면과 그 아래 호스트는 카탈로그를 읽지 못해도 맡아, 비서의 브라우저가 쓰지 못하게 한다")
    void ownsThisServiceWithoutCatalog() {
        when(catalog.manifests()).thenThrow(new IllegalStateException("down"));

        for (String url : List.of("https://assistant.example/tasks/1", "https://www.assistant.example:8443/", "https://ASSISTANT.example./tasks")) {
            assertThat(owners.owner(OWNER, url)).as(url).hasValueSatisfying(owner -> assertThat(owner.isOwnService()).isTrue());
        }
        assertThat(owners.byId(OWNER, SiteOwner.OWN_SERVICE)).map(SiteOwner::isOwnService).contains(true);
        assertThat(new OwnServiceProperties(List.of()).owns("https://assistant.example/")).as("설정이 비면 맡지 않는다").isFalse();
    }


    @Test
    @DisplayName("소문자 호스트 이름만 막을 수 있는 화면으로 보고, 비었거나 하나라도 모양이 틀리면 모르는 것으로 본다")
    void knowsOnlyPlainHosts() {
        for (String host : List.of("assistant.example", "a-1.assistant.example", "localhost")) {
            assertThat(new OwnServiceProperties(List.of(" " + host + " ", "")).known()).as(host).isTrue();
        }
        assertThat(new OwnServiceProperties(List.of(" ")).known()).isFalse();
        for (String wrong : List.of("https://assistant.example", "assistant.example:8443", "assistant.example/tasks", "Assistant.example", "assistant.example.",
            "*.assistant.example", ".assistant.example", "assistant..example", "비서.example")) {
            OwnServiceProperties properties = new OwnServiceProperties(List.of("other.example", wrong));
            assertThat(properties.known()).as(wrong).isFalse();
            assertThat(properties.malformed()).as(wrong).isEqualTo(1);
        }
    }


    @Test
    @DisplayName("연결 상태가 READY 일 때만 연결됐다고 하고 연결 화면 주소를 준다")
    void carriesConnectionState() {
        ConnectorConnection ready = mock(ConnectorConnection.class);
        when(ready.status()).thenReturn(ConnectionStatus.READY);
        assertThat(owners.owner(OWNER, "https://mail.google.com/")).hasValueSatisfying(owner -> {
            assertThat(owner.connected()).isFalse();
            assertThat(owner.link()).isEqualTo("/connections/gmail");
        });
        when(connections.findByUserIdAndConnectorId(7L, "gmail")).thenReturn(Optional.of(ready));
        assertThat(owners.owner(OWNER, "https://mail.google.com/")).map(SiteOwner::connected).contains(true);
    }


    @Test
    @DisplayName("카탈로그를 읽지 못하면 예외를 그대로 내 부르는 쪽이 열지 않게 한다")
    void catalogFailurePropagates() {
        when(catalog.manifests()).thenThrow(new IllegalStateException("down"));
        assertThatThrownBy(() -> owners.owner(OWNER, "https://mail.google.com/")).isInstanceOf(IllegalStateException.class);
    }


    @Test
    @DisplayName("번호로 찾으면 카탈로그에 있을 때만 플러그인과 연결 상태를 준다")
    void findsById() {
        ConnectorManifest gmail = mock(ConnectorManifest.class);
        when(gmail.id()).thenReturn("gmail");
        when(gmail.title()).thenReturn("Gmail");
        when(catalog.find("gmail")).thenReturn(Optional.of(gmail));
        when(catalog.find("nope")).thenReturn(Optional.empty());

        assertThat(owners.byId(OWNER, "gmail")).hasValueSatisfying(owner -> {
            assertThat(owner.title()).isEqualTo("Gmail");
            assertThat(owner.connected()).isFalse();
        });
        assertThat(owners.byId(OWNER, "nope")).isEmpty();
    }
}
