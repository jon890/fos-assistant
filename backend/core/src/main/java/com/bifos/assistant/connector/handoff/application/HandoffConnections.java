package com.bifos.assistant.connector.handoff.application;

import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.connector.action.application.CardBrowserKeys;
import com.bifos.assistant.browser.login.application.BrowserLogins;
import com.bifos.assistant.browser.login.application.BrowserRelogin;
import com.bifos.assistant.browser.login.application.dto.Relogin;
import com.bifos.assistant.connector.action.application.SavedLoginAlerts;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.ServiceConnectArgs;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.connection.application.ConnectionReadyFollowUps;
import com.bifos.assistant.connector.connection.application.ConnectionSecretCopies;
import com.bifos.assistant.connector.connection.application.ConnectorCatalogCache;
import com.bifos.assistant.connector.connection.application.ConnectorConnectionService;
import com.bifos.assistant.connector.connection.application.dto.ConnectorLoginRequired;
import com.bifos.assistant.connector.connection.application.port.ConnectionOAuth;
import com.bifos.assistant.connector.connection.domain.ConnectionValuesStored;
import com.bifos.assistant.connector.connection.domain.ConnectorConnection;
import com.bifos.assistant.connector.connection.domain.ConnectorToolPolicies;
import com.bifos.assistant.connector.connection.domain.type.ConnectionStatus;
import com.bifos.assistant.connector.connection.infra.ConnectorConnectionRepository;
import com.bifos.assistant.connector.handoff.application.dto.ConnectionCardView;
import com.bifos.assistant.connector.handoff.application.dto.ConnectionStartView;
import com.bifos.assistant.connector.handoff.infra.ConnectorHandoffRepository;
import com.bifos.assistant.hermes.domain.ConnectorManifest;
import com.bifos.assistant.hermes.domain.ConnectorUseCase;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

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
    private final ConnectionSecretCopies secretCopies;
    private final ConnectorConnectionService connectionService;
    private final ConnectorHandoffs handoffs;
    private final ConnectionReadyFollowUps readyFollowUps;
    private final BrowserRelogin relogin;
    private final BrowserLogins logins;
    private final SavedLoginAlerts alerts;
    private final CardBrowserKeys keys;
    private final HandoffLoginTurns loginTurns;
    /** 사용자와 플러그인마다 마지막으로 값을 저장한 시각이다. 사용자 수와 플러그인 수의 곱을 넘지 않는다. */
    private final Map<String, Instant> lastStored = new ConcurrentHashMap<>();


    /** 카드의 지금 내용이다. 대화가 주인의 것인지는 부르는 쪽이 이미 확인했다. */
    @Transactional(readOnly = true)
    public ConnectionCardView view(CurrentUser user, Long conversationId, UUID handoffId) {
        ConnectorAction action = open(user, conversationId, handoffId);
        String connectorId = ServiceConnectArgs.connectorOf(action);
        Optional<ConnectorConnection> connection = connections.findByUserIdAndConnectorId(user.id(), connectorId);
        String status = connection.map(ConnectorConnection::status).orElse(ConnectionStatus.DISCONNECTED).name();
        boolean saved = connection.filter(found -> savedSince(found, action.handoff().at())).isPresent();
        Optional<ConnectorManifest> found = manifest(connectorId);
        if (found.isEmpty()) {
            return new ConnectionCardView(connectorId, connectorId, status, saved, false, null, List.of(), List.of(), null, false);
        }
        ConnectorManifest manifest = found.get();
        ConnectionCardView.OAuth button = manifest.oauth() == null ? null
            : new ConnectionCardView.OAuth(manifest.oauth().provider(), oauth.ready(manifest), manifest.oauth().fields());
        return new ConnectionCardView(
            connectorId, manifest.title(), status, saved, true, button,
            manifest.fields().stream().map(ConnectionCardView.Field::from).toList(),
            manifest.useCases().stream().map(ConnectorUseCase::title).limit(ConnectionCardView.MAX_EXAMPLES).toList(),
            ConnectorToolPolicies.actionSummary(manifest), secretCopies.copied(user, connectorId));
    }


    /**
     * 칸이 없는 플러그인의 "연결하기" 다. 빈 값으로 연결 등록의 확인 도구를 한 번 돌린다. 통과하면 연결을 저장하고, 확인 도구가 로그인 화면에서 멈추면 먼저
     * 저장한 로그인으로 그 탭의 로그인을 해 본다(in-chat-login 설계 「로그인이 필요할 때의 순서」). 마쳤으면 확인을 한 번 더 돌고, 마치지 못했으면 카드 줄을 그
     * 탭의 로그인 카드로 바꾸고 다시 로그인이 남긴 로그인 탭(인증번호 단계 등)을 그 카드가 이어받는다. 로그인을 마치면 닫기가 확인을 한 번 더 돈다
     * (chat-service-connection 설계). 이 메서드는 트랜잭션 밖에서 돈다. 확인 호출과 다시 로그인이 트랜잭션 안으로 들어가면 안 된다. 연결되면 연결 화면의 등록과
     * 같이 전문 에이전트를 붙이고 정기 작업을 켠다({@link ConnectionReadyFollowUps}).
     *
     * @throws ApiException 그 밖의 확인 실패는 연결 등록과 같은 오류다
     */
    public ConnectionStartView start(CurrentUser user, Long conversationId, UUID handoffId) {
        ConnectorAction action = open(user, conversationId, handoffId);
        String connectorId = ServiceConnectArgs.connectorOf(action);
        ConnectorLoginRequired login;
        try {
            return register(user, connectorId);
        } catch (ConnectorLoginRequired stopped) {
            login = stopped;
        }
        // 사용자가 누른 단추라 실행 밖이다. 판단 실행은 그 카드를 낸 실행의 자식으로 세지 않는다
        // 남은 로그인 탭을 정리할 때 DB 를 다시 읽지 않게 시작하기 전에 한 번만 구한다
        BrowserKey browserKey = keys.of(action);
        Relogin result = relogin.attempt(browserKey, login.tab(), action.originExecutionId(), false);
        if (result.done()) {
            try {
                return register(user, connectorId);
            } catch (ConnectorLoginRequired again) {
                // 로그인했는데도 확인이 로그인 화면에서 멈췄다. 같은 탭으로 다시 해 보지 않고 사람에게 넘긴다
                login = again;
            }
        }
        // 막은 꺼내기는 카드와 상관없이 알린다
        alerts.blocked(user.id(), result);
        // 그사이 닫혔으면 바꾸지 못한다. 카드가 다시 읽고 닫힌 것을 안다
        boolean switched;
        try {
            switched = handoffs.toLogin(action, login.tab());
        } catch (RuntimeException ex) {
            // 카드가 이어받지 못한 로그인 탭과 로그인 잠금을 남기지 않는다
            relogin.discard(browserKey, result);
            throw ex;
        }
        if (!switched) {
            relogin.discard(browserKey, result);
            return new ConnectionStartView(ConnectionStartView.LOGIN);
        }
        loginTurns.noteSite(action, login.tab());
        logins.adopt(action.publicId(), browserKey, result);
        return new ConnectionStartView(ConnectionStartView.LOGIN);
    }


    /** 빈 값으로 연결을 등록한다. 쓸 수 있는 연결이 되면 전문 에이전트를 붙인다. */
    private ConnectionStartView register(CurrentUser user, String connectorId) {
        if (connectionService.register(user, connectorId, Map.of()).status() == ConnectionStatus.READY) {
            readyFollowUps.afterReady(user, connectorId);
        }
        return new ConnectionStartView(ConnectionStartView.CONNECTED);
    }


    /**
     * 카드가 뜬 뒤 값을 저장했는가. 붙여 넣기 등록과 단추 연결의 돌아오기가 낸 저장 사건({@link ConnectionValuesStored})을 JVM 메모리에 두고 본다.
     * 「연결 다시 확인」 은 확인 시각만 바꾸므로 보지 않는다. 연결 칸이 선택인 플러그인은 칸이 빈 채 확인이 통과한다. Control Plane 이 다시 뜨면 메모리가
     * 비므로, 칸 값이나 비밀 앞부분이 바뀐 시각(설정을 바꾼 시각)도 함께 본다.
     */
    private boolean savedSince(ConnectorConnection connection, Instant handoffAt) {
        if (connection.status() != ConnectionStatus.READY) {
            return false;
        }
        Instant stored = lastStored.get(key(connection.userId(), connection.connectorId()));
        Instant changed = connection.settingsChangedAt();
        return stored != null && stored.isAfter(handoffAt) || changed != null && changed.isAfter(handoffAt);
    }


    /** 값을 저장한 시각을 기억한다. 저장이 되돌려지면 사건이 오지 않는다. */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onStored(ConnectionValuesStored event) {
        lastStored.merge(key(event.userId(), event.connectorId()), event.at(), (before, after) -> after.isAfter(before) ? after : before);
    }


    private static String key(Long userId, String connectorId) {
        return userId + "/" + connectorId;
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
