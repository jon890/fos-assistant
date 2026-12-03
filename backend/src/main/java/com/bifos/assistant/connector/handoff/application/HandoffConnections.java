package com.bifos.assistant.connector.handoff.application;

import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.connection.application.ConnectorCatalogCache;
import com.bifos.assistant.connector.connection.application.port.ConnectionOAuth;
import com.bifos.assistant.connector.connection.domain.ConnectorConnection;
import com.bifos.assistant.connector.connection.domain.type.ConnectionStatus;
import com.bifos.assistant.connector.connection.infra.ConnectorConnectionRepository;
import com.bifos.assistant.connector.handoff.application.dto.ConnectionCardView;
import com.bifos.assistant.connector.handoff.infra.ConnectorHandoffRepository;
import com.bifos.assistant.hermes.application.dto.ConnectorManifest;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 대화의 연결 카드가 읽는 플러그인 선언과 연결 상태다({@code docs/features/browser/in-chat-login/design.md} 의 「PR5 연결 칸을 대화에서 받기」).
 *
 * <p>저장은 여기서 하지 않는다. 카드가 지금 연결 등록 API 와 단추 연결을 그대로 부르고, 저장이 끝나면 지금 닫기 API 로 카드를 닫는다. 주인의 대화에
 * 열린 {@code CONNECTION} 넘기기가 아니면 남의 대화와 같은 응답이다.
 */
@Service
@RequiredArgsConstructor
public class HandoffConnections {

    private final ConnectorHandoffRepository actions;
    private final ConnectorCatalogCache catalog;
    private final ConnectionOAuth oauth;
    private final ConnectorConnectionRepository connections;


    /** 카드의 지금 내용이다. 대화가 주인의 것인지는 부르는 쪽이 이미 확인했다. */
    @Transactional(readOnly = true)
    public ConnectionCardView view(CurrentUser user, Long conversationId, UUID handoffId) {
        ConnectorAction action = open(user, conversationId, handoffId);
        String connectorId = action.connectorId();
        Optional<ConnectorConnection> connection = connections.findByUserIdAndConnectorId(user.id(), connectorId);
        String status = connection.map(ConnectorConnection::status).orElse(ConnectionStatus.DISCONNECTED).name();
        boolean saved = connection.filter(found -> savedSince(found, action.handoff().at())).isPresent();
        Optional<ConnectorManifest> found = manifest(connectorId);
        if (found.isEmpty()) {
            return new ConnectionCardView(connectorId, connectorId, status, saved, false, null, List.of());
        }
        ConnectorManifest manifest = found.get();
        ConnectionCardView.OAuth button = manifest.oauth() == null ? null
            : new ConnectionCardView.OAuth(manifest.oauth().provider(), oauth.ready(manifest), manifest.oauth().fields());
        return new ConnectionCardView(
            connectorId, manifest.title(), status, saved, true, button,
            manifest.fields().stream().map(ConnectionCardView.Field::from).toList());
    }


    /**
     * 카드가 뜬 뒤 값을 저장해 확인을 통과했는가. 붙여 넣기 등록과 단추 연결의 돌아오기는 모두 확인을 통과한 뒤 확인 시각을 적는다. 연결 칸이 선택인 플러그인은
     * 카드가 뜰 때 이미 {@code READY} 라 상태만으로는 저장했는지 알 수 없다.
     */
    private static boolean savedSince(ConnectorConnection connection, Instant handoffAt) {
        return connection.status() == ConnectionStatus.READY && connection.checkedAt() != null && connection.checkedAt().isAfter(handoffAt);
    }


    /** 카탈로그를 읽지 못하면 빠진 플러그인처럼 칸 없이 낸다. 카드는 연결 화면으로 가는 길을 보인다. */
    private Optional<ConnectorManifest> manifest(String connectorId) {
        try {
            return catalog.find(connectorId);
        } catch (RuntimeException ex) {
            return Optional.empty();
        }
    }


    private ConnectorAction open(CurrentUser user, Long conversationId, UUID handoffId) {
        return actions.findByPublicId(handoffId)
            .filter(found -> Objects.equals(found.userId(), user.id()) && Objects.equals(found.conversationId(), conversationId))
            .filter(found -> found.handoff() != null && found.handoff().need() == HandoffNeed.CONNECTION
                && found.handoff().closedAt() == null)
            .orElseThrow(() -> new ApiException(ErrorCode.CONVERSATION_NOT_FOUND, "this conversation does not exist"));
    }
}
