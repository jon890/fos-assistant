package com.bifos.assistant.connector.action.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.chat.turn.application.ConversationNotices;
import com.bifos.assistant.connector.connection.application.ConnectorCatalogCache;
import com.bifos.assistant.connector.connection.domain.ConnectorConnection;
import com.bifos.assistant.connector.connection.domain.type.ConnectionStatus;
import com.bifos.assistant.connector.connection.infra.ConnectorConnectionRepository;
import com.bifos.assistant.hermes.application.dto.ConnectorManifest;
import com.bifos.assistant.mcp.application.dto.SiteOwner;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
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
    private final AgentExecutionRepository executions = mock(AgentExecutionRepository.class);
    private final ConversationNotices conversations = mock(ConversationNotices.class);
    private final CatalogSiteOwners owners = new CatalogSiteOwners(catalog, connections, executions, conversations);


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
    @DisplayName("연결 상태가 READY 일 때만 연결됐다고 하고 연결 화면 주소를 준다")
    void carriesConnectionState() {
        ConnectorConnection ready = mock(ConnectorConnection.class);
        when(ready.status()).thenReturn(ConnectionStatus.READY);
        assertThat(owners.owner(OWNER, "https://mail.google.com/")).hasValueSatisfying(owner -> {
            assertThat(owner.connected()).isFalse();
            assertThat(owner.available()).isTrue();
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
    @DisplayName("관리자가 끈 플러그인의 알림 줄은 그 실행의 대화에 남는다")
    void disabledNoticeGoesToConversation() {
        AgentExecution origin = mock(AgentExecution.class);
        when(origin.conversationId()).thenReturn(40L);
        when(executions.findById(31L)).thenReturn(Optional.of(origin));

        owners.noticeDisabled(31L);

        verify(conversations).post(40L, CatalogSiteOwners.DISABLED_NOTICE);
    }
}
