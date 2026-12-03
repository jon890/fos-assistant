package com.bifos.assistant.hermes.infra;

import com.bifos.assistant.hermes.application.dto.ConnectorOAuth.VaultAccess;
import com.bifos.assistant.hermes.application.dto.ConnectorRequestValues;
import com.bifos.assistant.hermes.application.port.ConnectorRequestValuesSource;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient.BindValues;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** {@link HttpHermesConnectorClient} 가 대시보드에 보내는 본문을 만드는 상태 없는 도우미다. 그 클래스에서 옮겼다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class HermesConnectorBodies {
    private static final JsonMapper MAPPER = JsonMapper.builder().build();
    private static final String OWNER_BROWSER = "owner_browser";


    /** 바인딩 설치의 {@code bind} 본문이다. guard, 끄기 요청, 값의 자리는 있을 때만 싣는다. */
    static Map<String, Object> bind(String vault, JsonNode guard, boolean cycleOff, BindValues values) {
        Map<String, Object> bind = new LinkedHashMap<>();
        bind.put("vault", vault);
        if (values != null && values.valuesUrl() != null) {
            bind.put("values_url", values.valuesUrl());
        } else if (values != null && values.relayUrl() != null) {
            bind.put("relay_url", values.relayUrl());
        } else if (values != null) {
            bind.put("values", values.values());
        }
        if (guard != null) {
            bind.put("guard", guard);
        }
        if (cycleOff) {
            bind.put("cycle", "off");
        }
        return bind;
    }


    /**
     * 실행 밖 호출의 본문에 그 연결의 값과 통로 주소를 넣는다(docs/features/platform/user-secret-store/design.md 의 「Control Plane 이 부르는 경로」).
     * 값이 없으면 본문은 그대로이고 대시보드가 보관 파일을 읽는다.
     */
    static void putValues(ObjectNode body, Optional<ConnectorRequestValues> values) {
        values.ifPresent(found -> {
            ObjectNode fields = body.putObject("values");
            found.values().forEach(fields::put);
            if (found.oauthTokenUrl() != null) {
                body.put("oauth_token_url", found.oauthTokenUrl());
            }
        });
    }


    /** 그 바인딩의 값을 찾는다. 찾는 쪽이 없으면(단위 테스트의 클라이언트) 값 없이 보낸다. */
    static Optional<ConnectorRequestValues> lookup(
        ObjectProvider<ConnectorRequestValuesSource> source, String profile, String connectorId) {
        ConnectorRequestValuesSource found = source == null ? null : source.getIfAvailable();
        return found == null ? Optional.empty() : found.forBinding(profile, connectorId);
    }


    /** 중계 주소가 null 이면 키를 싣지 않는다. 사용자 브라우저를 쓰지 않는 커넥터의 요청 본문은 그대로다. */
    static Map<String, Object> withOwnerBrowser(Map<String, Object> request, String ownerBrowser) {
        if (ownerBrowser == null) {
            return request;
        }
        Map<String, Object> body = new LinkedHashMap<>(request);
        body.put(OWNER_BROWSER, ownerBrowser);
        return body;
    }


    /** 수동 연결은 이전 본문 그대로 보내고, 단추 연결의 확인에만 대기 또는 본 모드를 싣는다. */
    static Map<String, Object> withOAuth(Map<String, Object> request, VaultAccess oauth) {
        if (oauth == null) {
            return request;
        }
        Map<String, Object> body = new LinkedHashMap<>(request);
        body.put("oauth", oauth.word());
        return body;
    }


    /** 승인 줄에 저장한 인자 글을 JSON object 로 읽는다. object 로 읽을 수 없으면 null 이다. */
    static JsonNode arguments(String argsJson) {
        try {
            JsonNode args = MAPPER.readTree(argsJson);
            return args != null && args.isObject() ? args : null;
        } catch (JacksonException ex) {
            return null;
        }
    }
}
