package com.bifos.assistant.connector.oauth.application.service;

import com.bifos.assistant.connector.oauth.application.support.ConnectorOAuthAlerts;
import com.bifos.assistant.connector.connection.application.ConnectorManifests;
import com.bifos.assistant.connector.oauth.application.dto.ConnectorOAuthApp;
import com.bifos.assistant.connector.oauth.application.dto.ConnectorOAuthAppStatus;
import com.bifos.assistant.hermes.application.dto.ConnectorOAuth.Credentials;
import com.bifos.assistant.crypto.domain.ServerSecretRecord;
import com.bifos.assistant.crypto.domain.ServerSecrets;
import com.bifos.assistant.hermes.domain.ConnectorManifest;
import com.bifos.assistant.hermes.domain.ConnectorOAuthDeclaration.AppScope;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.util.ArrayList;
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
    private final ConnectorManifests connectorManifests;
    private final ConnectorOAuthAlerts alerts;
    private final Object writes = new Object();


    public boolean storeAvailable() {
        return secrets.available();
    }


    public List<ConnectorOAuthAppStatus> list() {
        return users().values().stream().map(users -> status(users.getFirst(), users)).toList();
    }


    public ConnectorOAuthAppStatus save(String connectorId, String clientId, String clientSecret, String appSlug, Long adminId) {
        ConnectorManifest manifest = declaredApp(connectorId)
            .orElseThrow(() -> new ApiException(ErrorCode.CONNECTOR_NOT_FOUND, "connector has no OAuth app"));
        Map<String, String> metadata = Map.of(CLIENT_ID, credential(clientId));
        if (manifest.oauth().appScope() == AppScope.PLUGIN) {
            if (appSlug == null || !appSlug.matches("[A-Za-z0-9][A-Za-z0-9-]{0,99}")) {
                throw invalid();
            }
            metadata = Map.of(CLIENT_ID, clientId, APP_SLUG, appSlug);
        }
        String secret = credential(clientSecret);
        // 저장한 뒤 카탈로그를 읽다 실패하면 저장했는데 실패로 답하게 된다. 쓰기 전에 읽는다.
        Map<String, List<ConnectorManifest>> rows = users();
        List<ConnectorManifest> users = rows.getOrDefault(secretName(manifest), List.of(manifest));
        // 없는 줄에 두 요청이 동시에 쓰더라도 한 요청의 저장이 끝난 뒤 다음 요청이 읽는다.
        synchronized (writes) {
            if (manifest.oauth().appScope() == AppScope.SHARED && usedByAnotherSharedApp(manifest, metadata.get(CLIENT_ID), rows)) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "다른 앱 줄에 이미 넣은 client ID 예요. 줄마다 다른 앱을 넣어 주세요.");
            }
            secrets.write(secretName(manifest), secret, metadata, adminId);
        }
        alerts.appChanged(secretName(manifest));
        return status(manifest, users);
    }


    /** 대시보드에 보낼 앱 자격이다. client secret, client ID, 플러그인별 앱의 App 이름 가운데 하나라도 없으면 비어 있다. */
    public Optional<ConnectorOAuthApp> app(ConnectorManifest manifest) {
        if (manifest.oauth() == null) {
            return Optional.empty();
        }
        String name = secretName(manifest);
        Map<String, String> metadata = secrets.find(name).map(ServerSecretRecord::meta).orElse(Map.of());
        String clientId = metadata.get(CLIENT_ID);
        String slug = manifest.oauth().appScope() == AppScope.PLUGIN ? metadata.get(APP_SLUG) : null;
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
        for (ConnectorManifest manifest : connectorManifests.read()) {
            if (manifest.oauth() == null || !connectorIds.contains(manifest.id())) {
                continue;
            }
            String clientId = secrets.find(secretName(manifest)).filter(ServerSecretRecord::set)
                .map(row -> row.meta().get(CLIENT_ID)).orElse(null);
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
        return connectorManifests.find(connectorId)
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


    /** 앱 줄마다 그 앱을 쓰는 플러그인이다. 줄과 플러그인 모두 카탈로그 순서다. */
    private Map<String, List<ConnectorManifest>> users() {
        Map<String, List<ConnectorManifest>> users = new LinkedHashMap<>();
        for (ConnectorManifest manifest : connectorManifests.read()) {
            if (manifest.oauth() != null) {
                users.computeIfAbsent(secretName(manifest), name -> new ArrayList<>()).add(manifest);
            }
        }
        return users;
    }


    /**
     * 카탈로그의 다른 공유 앱 줄에 같은 client ID 가 있는가. 해제는 공유 앱을 제공자 이름으로만 나누므로, 두 줄이 같은 앱이면 한쪽의 마지막
     * 연결을 해제할 때 다른 쪽의 허락까지 거둔다.
     */
    private boolean usedByAnotherSharedApp(ConnectorManifest manifest, String clientId, Map<String, List<ConnectorManifest>> rows) {
        return rows.entrySet().stream()
            .filter(row -> !row.getKey().equals(secretName(manifest)) && row.getValue().getFirst().oauth().appScope() == AppScope.SHARED)
            .anyMatch(row -> secrets.find(row.getKey()).filter(ServerSecretRecord::set)
                .map(record -> clientId.equals(record.meta().get(CLIENT_ID))).orElse(false));
    }


    private ConnectorOAuthAppStatus status(ConnectorManifest manifest, List<ConnectorManifest> users) {
        ServerSecretRecord row = secrets.find(secretName(manifest)).orElse(null);
        Map<String, String> metadata = row == null ? Map.of() : row.meta();
        return new ConnectorOAuthAppStatus(
            manifest.id(), manifest.title(), users.stream().map(ConnectorManifest::title).toList(), manifest.oauth().provider(),
            metadata.get(CLIENT_ID), metadata.get(APP_SLUG),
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
}
