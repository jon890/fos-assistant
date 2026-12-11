package com.bifos.assistant.connector.oauth.application;

import com.bifos.assistant.connector.connection.application.ConnectorManifests;
import com.bifos.assistant.connector.oauth.application.dto.ConnectorOAuthApp;
import com.bifos.assistant.connector.oauth.application.dto.ConnectorOAuthAppStatus;
import com.bifos.assistant.hermes.application.dto.ConnectorOAuth.Credentials;
import com.bifos.assistant.crypto.domain.ServerSecretRecord;
import com.bifos.assistant.crypto.domain.ServerSecrets;
import com.bifos.assistant.hermes.application.dto.ConnectorManifest;
import com.bifos.assistant.hermes.application.dto.ConnectorOAuthDeclaration.AppScope;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** 카탈로그가 선언한 OAuth 앱의 client secret 을 서버 비밀값에 두고 공개 상태를 읽는다. */
@Service
@RequiredArgsConstructor
public class ConnectorOAuthApps {
    // UTF-8로 감싼 뒤에도 server_secret.sealed_value 열에 들어가는 길이다.
    private static final int MAX_CREDENTIAL_LENGTH = 512;
    private static final String APP_NAME_PREFIX = "oauth_app:";
    private static final String CLIENT_ID = "clientId";
    private static final String APP_SLUG = "appSlug";

    private final ServerSecrets secrets;
    private final HermesConnectorClient connectors;
    private final ConnectorOAuthAlerts alerts;
    private final Object writes = new Object();


    public boolean storeAvailable() {
        return secrets.available();
    }


    public List<ConnectorOAuthAppStatus> list() {
        Map<String, ConnectorManifest> apps = new LinkedHashMap<>();
        for (ConnectorManifest manifest : ConnectorManifests.read(connectors)) {
            if (manifest.oauth() != null) {
                apps.putIfAbsent(secretName(manifest), manifest);
            }
        }
        return apps.values().stream().map(this::status).toList();
    }


    public ConnectorOAuthAppStatus save(String connectorId, String clientId, String clientSecret, String appSlug, Long adminId) {
        ConnectorManifest manifest = declaredApp(connectorId)
            .orElseThrow(() -> new ApiException(ErrorCode.CONNECTOR_NOT_FOUND, "connector has no OAuth app"));
        Map<String, Object> metadata = Map.of(CLIENT_ID, credential(clientId));
        if (manifest.oauth().appScope() == AppScope.PLUGIN) {
            if (appSlug == null || !appSlug.matches("[A-Za-z0-9][A-Za-z0-9-]{0,99}")) {
                throw invalid();
            }
            metadata = Map.of(CLIENT_ID, clientId, APP_SLUG, appSlug);
        }
        String secret = credential(clientSecret);
        // 없는 줄에 두 요청이 동시에 쓰더라도 한 요청의 저장이 끝난 뒤 다음 요청이 읽는다.
        synchronized (writes) {
            secrets.write(secretName(manifest), secret, metadata, adminId);
        }
        alerts.appChanged(secretName(manifest));
        return status(manifest);
    }


    /** 대시보드에 보낼 앱 자격이다. client secret, client ID, 플러그인별 앱의 App 이름 가운데 하나라도 없으면 비어 있다. */
    public Optional<ConnectorOAuthApp> app(ConnectorManifest manifest) {
        if (manifest.oauth() == null) {
            return Optional.empty();
        }
        String name = secretName(manifest);
        Map<String, Object> metadata = secrets.find(name).map(ServerSecretRecord::meta).orElse(Map.of());
        String clientId = text(metadata, CLIENT_ID);
        String slug = manifest.oauth().appScope() == AppScope.PLUGIN ? text(metadata, APP_SLUG) : null;
        if (clientId == null || (slug == null && manifest.oauth().appScope() == AppScope.PLUGIN)) {
            return Optional.empty();
        }
        return secrets.read(name).filter(secret -> !secret.isBlank())
            .map(secret -> new ConnectorOAuthApp(name, new Credentials(clientId, secret), slug));
    }


    /**
     * 그 플러그인들의 앱 줄에 적힌 client ID 다. 해제할 때 다른 연결이 같은 앱을 쓰는지 비교하는 데 쓴다. 카탈로그에 없거나 선언이 없거나 앱 줄이
     * 비었으면 그 플러그인은 답에 없다. client secret 은 읽지 않는다.
     */
    public Map<String, String> clientIds(Collection<String> connectorIds) {
        Map<String, String> found = new LinkedHashMap<>();
        for (ConnectorManifest manifest : ConnectorManifests.read(connectors)) {
            if (manifest.oauth() == null || !connectorIds.contains(manifest.id())) {
                continue;
            }
            String clientId = secrets.find(secretName(manifest)).filter(ServerSecretRecord::set)
                .map(row -> text(row.meta(), CLIENT_ID)).orElse(null);
            if (clientId != null) {
                found.put(manifest.id(), clientId);
            }
        }
        return found;
    }


    public void clear(String connectorId, Long adminId) {
        Optional<ConnectorManifest> manifest = declaredApp(connectorId);
        synchronized (writes) {
            String name = manifest.map(ConnectorOAuthApps::secretName).orElseGet(() -> previousPluginApp(connectorId));
            secrets.clear(name, adminId);
        }
    }


    private Optional<ConnectorManifest> declaredApp(String connectorId) {
        return ConnectorManifests.find(connectors, connectorId)
            .filter(manifest -> manifest.oauth() != null);
    }


    /** 카탈로그에서 빠진 플러그인은 그 플러그인 명의로 이미 저장된 앱만 비울 수 있다. */
    private String previousPluginApp(String connectorId) {
        String name = APP_NAME_PREFIX + "github:" + connectorId;
        if (!connectorId.matches("[a-z0-9][a-z0-9-]{0,63}") || !secrets.exists(name)) {
            throw new ApiException(ErrorCode.CONNECTOR_NOT_FOUND, "connector has no OAuth app");
        }
        return name;
    }


    private ConnectorOAuthAppStatus status(ConnectorManifest manifest) {
        ServerSecretRecord row = secrets.find(secretName(manifest)).orElse(null);
        Map<String, Object> metadata = row == null ? Map.of() : row.meta();
        return new ConnectorOAuthAppStatus(
            manifest.id(), manifest.title(), manifest.oauth().provider(),
            text(metadata, CLIENT_ID), text(metadata, APP_SLUG),
            row != null && row.set(), row == null ? null : row.prefix(),
            row == null ? null : row.updatedBy(), row == null ? null : row.updatedAt());
    }


    private static String secretName(ConnectorManifest manifest) {
        String prefix = APP_NAME_PREFIX + manifest.oauth().provider();
        return manifest.oauth().appScope() == AppScope.PLUGIN ? prefix + ":" + manifest.id() : prefix;
    }


    private static String credential(String value) {
        if (value == null || value.isBlank() || value.length() > MAX_CREDENTIAL_LENGTH
            || value.chars().anyMatch(ch -> Character.isWhitespace(ch) || Character.isISOControl(ch))) {
            throw invalid();
        }
        return value;
    }


    private static ApiException invalid() {
        return new ApiException(ErrorCode.VALIDATION_FAILED, "connector values are invalid");
    }


    private static String text(Map<String, Object> metadata, String key) {
        Object value = metadata.get(key);
        return value instanceof String text ? text : null;
    }
}
