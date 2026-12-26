package com.bifos.assistant.connector.handoff.application;

import com.bifos.assistant.browser.login.application.BrowserLogins;
import static com.bifos.assistant.testsupport.TestCardBrowserKeys.cardKeys;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.connector.action.domain.ActionHandoff;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.ControlPlaneActions;
import com.bifos.assistant.connector.action.domain.ServiceConnectArgs;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.connection.application.ConnectionReadyFollowUps;
import com.bifos.assistant.connector.connection.application.ConnectionSecretCopies;
import com.bifos.assistant.connector.connection.application.ConnectorCatalogCache;
import com.bifos.assistant.connector.connection.application.ConnectorConnectionService;
import com.bifos.assistant.connector.connection.application.dto.ConnectionSnapshot;
import com.bifos.assistant.connector.connection.application.dto.ConnectorLoginRequired;
import com.bifos.assistant.connector.connection.application.port.ConnectionOAuth;
import com.bifos.assistant.connector.connection.domain.type.ConnectionStatus;
import com.bifos.assistant.connector.connection.infra.ConnectorConnectionRepository;
import com.bifos.assistant.connector.handoff.application.dto.ConnectionStartView;
import com.bifos.assistant.connector.handoff.infra.ConnectorHandoffRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 칸이 없는 플러그인 연결 카드의 "연결하기" 다(chat-service-connection 설계 「PR2 후반의 칸 없는 플러그인 로그인」). */
class HandoffConnectionsStartTest {

    private static final CurrentUser OWNER = new CurrentUser(7L, "dad@example.com", "아빠", 1L, UserRole.MEMBER);
    private final ConnectorHandoffRepository repository = mock(ConnectorHandoffRepository.class);
    private final ConnectorConnectionService service = mock(ConnectorConnectionService.class);
    private final ConnectorHandoffs handoffs = mock(ConnectorHandoffs.class);
    private final ConnectionReadyFollowUps readyFollowUps = mock(ConnectionReadyFollowUps.class);
    private final HandoffLoginTurns loginTurns = mock(HandoffLoginTurns.class);
    private final HandoffConnections connections = new HandoffConnections(repository, mock(ConnectorCatalogCache.class),
        mock(ConnectionOAuth.class), mock(ConnectorConnectionRepository.class), mock(ConnectionSecretCopies.class), service, handoffs, readyFollowUps, mock(BrowserLogins.class), cardKeys(), loginTurns);
    private final UUID id = UUID.randomUUID();
    private final ConnectorAction action = mock(ConnectorAction.class);


    HandoffConnectionsStartTest() {
        when(action.userId()).thenReturn(7L);
        when(action.conversationId()).thenReturn(40L);
        when(action.connectorId()).thenReturn(ControlPlaneActions.CONNECTOR_ID);
        when(action.hermesTool()).thenReturn(ControlPlaneActions.hermesTool(ControlPlaneActions.SERVICE_CONNECT));
        when(action.toolName()).thenReturn(ControlPlaneActions.SERVICE_CONNECT);
        when(action.argsJson()).thenReturn(ServiceConnectArgs.plugin("shop", false).json());
        when(action.handoff()).thenReturn(ActionHandoff.open(HandoffNeed.CONNECTION, null, Instant.parse("2026-12-05T00:00:00Z")));
        when(action.publicId()).thenReturn(id);
        when(action.originExecutionId()).thenReturn(11L);
        when(repository.findByPublicId(id)).thenReturn(Optional.of(action));
        when(handoffs.toLogin(any(), any())).thenReturn(true);
    }


    @Test
    @DisplayName("확인이 통과하면 연결을 저장하고 연결 화면의 등록과 같이 전문 에이전트를 붙이며 카드는 그대로 둔다")
    void connectedWhenCheckPasses() {
        ConnectionSnapshot registered = snapshot(ConnectionStatus.READY);
        when(service.register(OWNER, "shop", Map.of())).thenReturn(registered);

        assertThat(connections.start(OWNER, 40L, id).result()).isEqualTo(ConnectionStartView.CONNECTED);

        verify(service).register(OWNER, "shop", Map.of());
        verify(readyFollowUps).afterReady(OWNER, "shop");
        verify(handoffs, never()).toLogin(any(), any());
    }


    @Test
    @DisplayName("확인이 통과했어도 연결이 READY 가 아니면 전문 에이전트를 만들지 않는다")
    void noSpecialistWhenNotReady() {
        ConnectionSnapshot registered = snapshot(ConnectionStatus.PENDING);
        when(service.register(OWNER, "shop", Map.of())).thenReturn(registered);

        assertThat(connections.start(OWNER, 40L, id).result()).isEqualTo(ConnectionStartView.CONNECTED);

        verify(readyFollowUps, never()).afterReady(any(), any());
    }


    @Test
    @DisplayName("확인 도구가 로그인 화면에서 멈추면 전문 에이전트를 만들지 않는다")
    void noSpecialistWhenLoginRequired() {
        ConnectorLoginRequired login = mock(ConnectorLoginRequired.class);
        when(login.tab()).thenReturn("TAB9");
        when(service.register(OWNER, "shop", Map.of())).thenThrow(login);

        connections.start(OWNER, 40L, id);

        verify(readyFollowUps, never()).afterReady(any(), any());
    }


    private static ConnectionSnapshot snapshot(ConnectionStatus status) {
        ConnectionSnapshot snapshot = mock(ConnectionSnapshot.class);
        when(snapshot.status()).thenReturn(status);
        return snapshot;
    }


    @Test
    @DisplayName("확인 도구가 로그인 화면에서 멈추면 저장한 로그인을 대신 넣지 않고 카드 줄을 그 탭의 로그인 카드로 바꾸고 사이트를 적는다")
    void switchesToLoginWhenCheckStopsAtLogin() {
        ConnectorLoginRequired login = mock(ConnectorLoginRequired.class);
        when(login.tab()).thenReturn("TAB9");
        when(service.register(OWNER, "shop", Map.of())).thenThrow(login);

        assertThat(connections.start(OWNER, 40L, id).result()).isEqualTo(ConnectionStartView.LOGIN);

        verify(handoffs).toLogin(action, "TAB9");
        verify(loginTurns).noteSite(action, "TAB9");
    }


    @Test
    @DisplayName("그 밖의 확인 실패는 그대로 알리고 카드를 바꾸지 않는다")
    void otherFailuresPassThrough() {
        when(service.register(OWNER, "shop", Map.of())).thenThrow(new ApiException(ErrorCode.CONNECTOR_UNAVAILABLE, "down"));

        assertThatThrownBy(() -> connections.start(OWNER, 40L, id)).isInstanceOf(ApiException.class);

        verify(handoffs, never()).toLogin(any(), any());
    }
}
