package com.bifos.assistant.connector.oauth.application.service;

import com.bifos.assistant.connector.oauth.application.support.ConnectorOAuthAlerts;
import com.bifos.assistant.connector.oauth.application.support.ConnectorOAuthSigner;
import com.bifos.assistant.connector.connection.application.ConnectorManifests;
import com.bifos.assistant.connector.connection.application.dto.ConnectionAccessToken;
import com.bifos.assistant.connector.connection.application.dto.ConnectionOAuthRevoke;
import com.bifos.assistant.connector.connection.application.dto.ConnectionOAuthRevoke.Status;
import com.bifos.assistant.connector.connection.application.port.ConnectionOAuth;
import com.bifos.assistant.connector.connection.domain.ConnectionSecrets;
import com.bifos.assistant.connector.connection.domain.ConnectionSecrets.OAuthGrant;
import com.bifos.assistant.connector.connection.domain.ConnectorConnection;
import com.bifos.assistant.connector.connection.domain.type.ConnectionStatus;
import com.bifos.assistant.connector.connection.infra.ConnectorConnectionRepository;
import com.bifos.assistant.connector.connection.infra.ConnectorSecretStore;
import com.bifos.assistant.connector.oauth.application.dto.ConnectorOAuthApp;
import com.bifos.assistant.connector.oauth.application.dto.ConnectorOAuthRefresh;
import com.bifos.assistant.hermes.domain.ConnectorCallError;
import com.bifos.assistant.hermes.domain.ConnectorManifest;
import com.bifos.assistant.hermes.application.dto.ConnectorOAuth.Outcome;
import com.bifos.assistant.hermes.domain.ConnectorOAuthDeclaration;
import com.bifos.assistant.hermes.application.port.HermesConnectorOAuthClient;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/** 연결의 등록, 확인, 해제가 맡긴 단추 연결의 일을 한다. */
@Slf4j
@Component
@RequiredArgsConstructor
public class ConnectorOAuthConnections implements ConnectionOAuth {
    private final ConnectorConnectionRepository connections;
    private final ConnectorManifests connectorManifests;
    private final HermesConnectorOAuthClient oauth;
    private final ConnectorOAuthApps apps;
    private final ConnectorOAuthSigner signer;
    private final ConnectorOAuthTokens tokens;
    private final ConnectorOAuthAlerts alerts;
    private final ConnectorSecretStore secrets;


    @Override
    public boolean ready(ConnectorManifest manifest) {
        return signer.available() && apps.app(manifest).isPresent();
    }


    @Override
    public Optional<String> tokenUrl(long connectionId) {
        return signer.callUrl(connectionId);
    }


    @Override
    public Optional<String> runTokenUrl(long connectionId) {
        Optional<String> url = signer.currentUrl(connectionId);
        url.ifPresent(found -> tokens.opened(connectionId));
        return url;
    }


    @Override
    public ConnectionAccessToken accessToken(long connectionId, String rejected) {
        boolean usable = connections.findById(connectionId)
            .filter(found -> found.status() != ConnectionStatus.DISCONNECTED && found.fields().auth().usesOAuth()
                && !found.fields().auth().reconnectRequired())
            .isPresent();
        if (!usable) {
            return ConnectionAccessToken.failed(ConnectorCallError.CREDENTIAL_REJECTED);
        }
        ConnectorOAuthRefresh answer = rejected == null
            ? tokens.refresh(connectionId, ConnectorOAuthPassage.FRESH) : tokens.replace(connectionId, rejected, ConnectorOAuthPassage.FRESH);
        return switch (answer.outcome()) {
            case OK -> ConnectionAccessToken.of(answer.token().accessToken());
            // 암호문에 refresh token 이 없거나(MISSING) 서비스가 갱신을 거절했다. 다시 연결해야 받을 수 있다.
            case MISSING, GRANT_REVOKED -> ConnectionAccessToken.failed(ConnectorCallError.CREDENTIAL_REJECTED);
            default -> ConnectionAccessToken.failed(ConnectorCallError.UNAVAILABLE);
        };
    }


    @Override
    public <T> T underRefreshLock(long connectionId, Supplier<T> work) {
        return tokens.underRefreshLock(connectionId, work);
    }


    @Override
    public Optional<ConnectorCallError> refreshForCheck(long connectionId) {
        return switch (tokens.refresh(connectionId, null).outcome()) {
            // 다시 연결 필요였으면 갱신이 이미 표시를 지우고 끊김 알림을 읽음으로 바꿨다.
            case OK -> Optional.empty();
            // 암호문에 refresh token 이 없다. 막지 않고 확인 도구의 실패로 준비 안 됨을 남겨 다시 연결하게 한다.
            case MISSING -> Optional.empty();
            // 갱신이 이미 다시 연결 필요와 알림을 남겼다.
            case GRANT_REVOKED -> Optional.of(ConnectorCallError.CREDENTIAL_REJECTED);
            default -> Optional.of(ConnectorCallError.UNAVAILABLE);
        };
    }


    /**
     * 취소 범위는 {@code docs/features/connectors/connector-oauth/design.md} 의 「취소 범위」 가 갖는다. 취소는 그 앱의 허락 전체를 없애므로,
     * 같은 사용자의 다른 연결이 그 앱을 쓰고 있으면 취소하지 않는다. 단추 연결끼리는 공유 앱이면 제공자가, 플러그인마다 두는 앱이면 앱 줄의
     * client ID 가 같을 때 같은 앱이다. 직접 입력한 연결은 같은 서비스이면 제공자 이름이 달라도 입력한 client ID 로 비교한다.
     */
    @Override
    public ConnectionOAuthRevoke revoke(ConnectorConnection connection, Optional<ConnectorManifest> manifest) {
        if (!connection.fields().auth().usesOAuth()) {
            return null;
        }
        ConnectorOAuthDeclaration declared = manifest.map(ConnectorManifest::oauth).orElse(null);
        if (declared == null) {
            // 카탈로그에서 빠졌거나 선언이 사라져 어느 앱의 허락인지 알 수 없다.
            return new ConnectionOAuthRevoke(Status.FAILED, null, null);
        }
        ConnectionOAuthRevoke failed = new ConnectionOAuthRevoke(Status.FAILED, declared.settingsUrl(), declared.installSettingsUrl());
        try {
            OAuthGrant grant = secrets.openSecrets(connection).map(ConnectionSecrets::oauth).orElse(null);
            if (grant == null || grant.clientId() == null || !declared.provider().equals(grant.provider())) {
                return failed;
            }
            if (sharedByAnother(connection, declared, grant.clientId())) {
                return new ConnectionOAuthRevoke(Status.FAILED, declared.settingsUrl(), declared.installSettingsUrl(), true);
            }
            ConnectorOAuthApp app = apps.app(manifest.orElseThrow()).orElse(null);
            if (app == null) {
                return failed;
            }
            // Google 은 refresh token 만으로 허락을 취소한다. 앱 자격이 필요한 제공자에는 발급 앱의 자격이 있을 때만 요청한다.
            boolean tokenOnlyRevoke = switch (grant.provider()) {
                case "google", "google-agent" -> true;
                default -> false;
            };
            if (!tokenOnlyRevoke && !grant.clientId().equals(app.credentials().clientId())) {
                return failed;
            }
            Outcome outcome = oauth.revoke(connection.vault(), connection.connectorId(), app.credentials(), null, grant.refreshToken());
            if (outcome != Outcome.OK) {
                log.warn("connector OAuth revoke did not succeed connection={} outcome={}", connection.id(), outcome);
                return failed;
            }
            return new ConnectionOAuthRevoke(Status.REVOKED, null, declared.installSettingsUrl());
        } catch (RuntimeException ex) {
            // 예외 메시지와 원격 응답에는 토큰과 앱 자격이 섞일 수 있어 종류만 남긴다.
            log.warn("connector OAuth revoke failed connection={} exception={}", connection.id(), ex.getClass().getSimpleName());
            return failed;
        }
    }


    /** 같은 사용자의 다른 준비된 연결에 같은 앱의 허락이 남는지 본다. 앱을 읽을 수 없는 같은 서비스 연결이 있으면 취소를 건너뛴다. */
    private boolean sharedByAnother(ConnectorConnection connection, ConnectorOAuthDeclaration declared, String clientId) {
        List<ConnectorConnection> others = connections.findByUserId(connection.userId()).stream()
            .filter(other -> !other.id().equals(connection.id()) && other.status() == ConnectionStatus.READY)
            .toList();
        if (others.isEmpty()) {
            return false;
        }
        Map<String, ConnectorOAuthDeclaration> sameService = connectorManifests.read().stream()
            .filter(manifest -> manifest.oauth() != null && declared.sameService(manifest.oauth()))
            .collect(Collectors.toMap(ConnectorManifest::id, ConnectorManifest::oauth, (first, second) -> first));
        return others.stream().anyMatch(other -> sharesApp(other, declared, sameService.get(other.connectorId()), clientId));
    }


    private boolean sharesApp(
        ConnectorConnection other, ConnectorOAuthDeclaration declared, ConnectorOAuthDeclaration otherDeclaration, String clientId) {
        if (other.fields().auth().usesOAuth()) {
            if (otherDeclaration == null && !declared.provider().equals(other.fields().auth().provider())) {
                return false;
            }
            return matchingApp(other, clientId,
                () -> secrets.openSecrets(other).map(ConnectionSecrets::oauth).map(OAuthGrant::clientId).orElse(null));
        }
        return otherDeclaration != null && otherDeclaration.clientIdField() != null
            && matchingApp(other, clientId, () -> secrets.open(other).map(values -> values.get(otherDeclaration.clientIdField())).orElse(null));
    }


    private boolean matchingApp(ConnectorConnection other, String clientId, Supplier<String> readClientId) {
        try {
            String otherClientId = readClientId.get();
            return otherClientId == null || otherClientId.isBlank() || otherClientId.trim().equals(clientId);
        } catch (IllegalStateException ex) {
            log.warn("connector OAuth client id read failed connection={} exception={}", other.id(), ex.getClass().getSimpleName());
            return true;
        }
    }


    @Override
    public void forget(ConnectorConnection connection) {
        tokens.forget(connection.id());
        alerts.reconnected(connection.userId(), connection.id());
    }
}
