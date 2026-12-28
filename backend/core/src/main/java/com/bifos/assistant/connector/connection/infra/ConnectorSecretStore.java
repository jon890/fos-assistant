package com.bifos.assistant.connector.connection.infra;

import com.bifos.assistant.connector.connection.domain.ConnectionSecrets;
import com.bifos.assistant.connector.connection.domain.ConnectionSecrets.OAuthGrant;
import com.bifos.assistant.connector.connection.domain.ConnectorConnection;
import com.bifos.assistant.crypto.domain.KeyOwner;
import com.bifos.assistant.crypto.domain.OwnedTextCipher;
import com.bifos.assistant.crypto.domain.SealedText;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * 연결 값을 연결 줄의 암호문 칸에 감싸 두고 푼다(docs/features/platform/user-secret-store/design.md 의 「값 보관」).
 *
 * <p>감싸기는 연결 주인의 데이터 key 다. AAD 에 연결 번호와 사용자 번호가 들어가 다른 줄이나 다른 사용자로 옮긴 암호문은 풀리지 않는다.
 * 쓰기는 부르는 쪽이 주인 행을 잠근 트랜잭션 안에서 한다. 값과 암호문은 로그와 예외 메시지에 넣지 않는다.
 */
@Component
@RequiredArgsConstructor
public class ConnectorSecretStore {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final int VERSION = 1;
    private static final String VALUES = "values";
    private static final String OAUTH = "oauth";

    private final OwnedTextCipher cipher;
    private final ConnectorConnectionRepository connections;


    /**
     * 값을 저장할 수 있는가를 확인 도구를 부르기 전에 본다. 저장할 수 없으면 아무것도 쓰지 않고 끝난다.
     *
     * @throws ApiException {@link ErrorCode#SECRET_STORE_UNAVAILABLE}. KEK 가 없다
     */
    public void requireAvailable() {
        if (!cipher.enabled()) {
            throw unavailable();
        }
    }


    /**
     * 값을 감싸 그 연결 줄에 쓰고, 넘긴 엔티티도 새 암호문을 보게 한다. 저장한 뒤에만 부른다. 단추 연결의 refresh token 은 남기지 않는다.
     * 붙여 넣기 등록이 단추 연결을 붙여 넣기로 바꿀 때 refresh token 이 남지 않게 하려는 것이다.
     *
     * @throws ApiException {@link ErrorCode#SECRET_STORE_UNAVAILABLE}. KEK 가 없거나 데이터 key 를 풀지 못했다
     */
    public void seal(ConnectorConnection connection, Map<String, String> values) {
        seal(connection, values, null);
    }


    /**
     * 칸 값과 단추 연결의 refresh token 을 함께 감싸 쓴다(설계 「PR2 단추 연결」).
     *
     * @param oauth 단추 연결의 허락. 없으면 null
     * @throws ApiException {@link ErrorCode#SECRET_STORE_UNAVAILABLE}. KEK 가 없거나 데이터 key 를 풀지 못했다
     */
    public void seal(ConnectorConnection connection, Map<String, String> values, OAuthGrant oauth) {
        ObjectNode root = JSON.createObjectNode().put("v", VERSION);
        ObjectNode fields = root.putObject(VALUES);
        values.forEach(fields::put);
        if (oauth != null) {
            ObjectNode grant = root.putObject(OAUTH).put("provider", oauth.provider()).put("refresh_token", oauth.refreshToken());
            if (oauth.clientId() != null) {
                grant.put("client_id", oauth.clientId());
            }
            ArrayNode scopes = grant.putArray("granted_scopes");
            oauth.grantedScopes().forEach(scopes::add);
        }
        final Optional<SealedText> sealed;
        try {
            sealed = cipher.seal(KeyOwner.user(connection.userId()), aad(connection.id(), connection.userId()), JSON.writeValueAsString(root));
        } catch (IllegalStateException ex) {
            throw unavailable();
        }
        SealedText text = sealed.orElseThrow(ConnectorSecretStore::unavailable);
        connections.writeSecrets(connection.id(), text.content(), text.keyId());
        connection.secretsWritten(text.content(), text.keyId());
    }


    /** 해제할 때 두 칸을 비운다. */
    public void clear(ConnectorConnection connection) {
        connections.clearSecrets(connection.id());
        connection.secretsWritten(null, null);
    }


    /**
     * 그 연결의 값을 푼다. 줄을 지금 다시 읽는다.
     *
     * <p>실행 밖 호출(docs/features/platform/user-secret-store/design.md 의 「Control Plane 이 부르는 경로」)도 이 값을 본문에 넣는다.
     * 빈 값이면 본문에 값을 넣지 않고, 대시보드가 부르지 않고 거절한다.
     *
     * @return 암호문이 없으면 빈 값이다
     * @throws IllegalStateException 풀리지 않거나 모르는 모양이다. 빈 값으로 보면 다음 등록이 남은 값을 덮는다
     */
    public Optional<Map<String, String>> open(ConnectorConnection connection) {
        return open(connection.id(), connection.userId());
    }


    /** {@link #open(ConnectorConnection)} 와 같다. 엔티티 없이 연결 번호와 주인 번호로 푼다. 트랜잭션 밖의 설치와 값 받기가 쓴다. */
    public Optional<Map<String, String>> open(long connectionId, long userId) {
        return openSecrets(connectionId, userId).map(ConnectionSecrets::values);
    }


    /**
     * 칸 값과 단추 연결의 refresh token 을 함께 푼다. 줄을 지금 다시 읽는다.
     *
     * @return 암호문이 없으면 빈 값이다
     * @throws IllegalStateException 풀리지 않거나 모르는 모양이다
     */
    public Optional<ConnectionSecrets> openSecrets(ConnectorConnection connection) {
        return openSecrets(connection.id(), connection.userId());
    }


    /** {@link #openSecrets(ConnectorConnection)} 와 같다. 엔티티 없이 연결 번호와 주인 번호로 푼다. */
    public Optional<ConnectionSecrets> openSecrets(long connectionId, long userId) {
        Optional<SealedSecrets> row = connections.readSecrets(connectionId);
        if (row.isEmpty() || row.get().getSealed() == null) {
            return Optional.empty();
        }
        String plain = cipher.open(row.get().getKeyId(), KeyOwner.user(userId), aad(connectionId, userId), row.get().getSealed())
            .orElseThrow(() -> new IllegalStateException("connector secrets cannot be opened"));
        return Optional.of(parse(plain));
    }


    private static ConnectionSecrets parse(String plain) {
        try {
            JsonNode root = JSON.readTree(plain);
            JsonNode values = root == null ? null : root.get(VALUES);
            if (root == null || root.path("v").asInt(0) != VERSION || values == null || !values.isObject()) {
                throw unknownShape();
            }
            Map<String, String> result = new LinkedHashMap<>();
            for (Map.Entry<String, JsonNode> entry : values.properties()) {
                if (!entry.getValue().isString()) {
                    throw unknownShape();
                }
                result.put(entry.getKey(), entry.getValue().asString());
            }
            return new ConnectionSecrets(result, oauth(root.get(OAUTH)));
        } catch (JacksonException ex) {
            throw new IllegalStateException("connector secrets are not JSON");
        }
    }


    /** {@code oauth} 칸이다. 없으면 null 이다. PR1b 가 쓴 암호문은 이 칸이 없다. */
    private static OAuthGrant oauth(JsonNode node) {
        if (node == null || node.isNull()) {
            return null;
        }
        JsonNode provider = node.get("provider");
        JsonNode clientId = node.get("client_id");
        JsonNode refresh = node.get("refresh_token");
        JsonNode scopes = node.get("granted_scopes");
        if (!node.isObject() || provider == null || !provider.isString() || provider.asString().isBlank()
            || clientId != null && (!clientId.isString() || clientId.asString().isBlank())
            || refresh == null || !refresh.isString() || refresh.asString().isBlank() || scopes == null || !scopes.isArray()) {
            throw unknownShape();
        }
        List<String> granted = new ArrayList<>();
        for (JsonNode scope : scopes) {
            if (!scope.isString()) {
                throw unknownShape();
            }
            granted.add(scope.asString());
        }
        return new OAuthGrant(provider.asString(), clientId == null ? null : clientId.asString(), refresh.asString(), granted);
    }


    private static IllegalStateException unknownShape() {
        return new IllegalStateException("connector secrets have an unknown shape");
    }


    private static String aad(long connectionId, long userId) {
        return "connector_connection.secrets:" + connectionId + ":" + userId;
    }


    private static ApiException unavailable() {
        return new ApiException(ErrorCode.SECRET_STORE_UNAVAILABLE, "connector values cannot be stored");
    }
}
