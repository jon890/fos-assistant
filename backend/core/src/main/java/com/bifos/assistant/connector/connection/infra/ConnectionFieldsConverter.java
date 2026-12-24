package com.bifos.assistant.connector.connection.infra;

import com.bifos.assistant.connector.connection.domain.ConnectionAuth;
import com.bifos.assistant.connector.connection.domain.ConnectionFields;
import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;
import com.bifos.assistant.connector.connection.domain.ConnectorConnection;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * {@link ConnectionFields} 를 JSON 텍스트 열로 읽고 쓴다.
 *
 * <p>MySQL {@code JSON} 타입을 쓰지 않는 까닭은 {@code backend/docs/data-schema.md} 의 「connector_connection」 에 있다.
 * {@code domain} 이 {@code infra} 를 가리키지 않도록 그 타입의 모든 칸에 자동으로 적용한다.
 */
@Converter(autoApply = true)
public class ConnectionFieldsConverter implements AttributeConverter<ConnectionFields, String> {
    private static final JsonMapper MAPPER = JsonMapper.builder().build();
    private static final String VALUES = "values";
    private static final String SECRET_PREFIXES = "secretPrefixes";
    private static final String AUTH = "auth";
    private static final String METHOD = "method";
    private static final String PROVIDER = "provider";
    private static final String RECONNECT_REQUIRED = "reconnectRequired";
    private static final String FORMER_AGENTS = "formerAgents";
    private static final String MADE_AGENT = "madeAgent";


    @Override
    public String convertToDatabaseColumn(ConnectionFields attribute) {
        ConnectionFields fields = attribute == null ? ConnectionFields.empty() : attribute;
        ObjectNode root = MAPPER.createObjectNode();
        fields.values().forEach(root.putObject(VALUES)::put);
        fields.secretPrefixes().forEach(root.putObject(SECRET_PREFIXES)::put);
        // 수동 연결은 옛 모양을 쓰므로 이미 열의 최대 길이에 이른 행도 계속 저장할 수 있다.
        if (fields.auth().usesOAuth()) {
            root.putObject(AUTH).put(METHOD, "oauth").put(PROVIDER, fields.auth().provider())
                .put(RECONNECT_REQUIRED, fields.auth().reconnectRequired());
        } else if (fields.auth().reconnectRequired()) {
            // 옮기지 못한 직접 입력 연결만 표시를 둔다. 표시가 없는 직접 입력 연결은 옛 모양 그대로다.
            root.putObject(AUTH).put(METHOD, "manual").put(RECONNECT_REQUIRED, true);
        }
        String column = MAPPER.writeValueAsString(root);
        if (fields.formerAgents().isEmpty() && fields.madeAgent() == null) {
            return column;
        }
        if (!fields.formerAgents().isEmpty()) {
            ArrayNode former = root.putArray(FORMER_AGENTS);
            fields.formerAgents().forEach(former::add);
        }
        if (fields.madeAgent() != null) {
            root.put(MADE_AGENT, fields.madeAgent());
        }
        String remembered = MAPPER.writeValueAsString(root);
        // 칸 값이 이미 열을 채웠으면 붙었던 에이전트의 기록을 버린다. 그 기록 때문에 연결을 저장하지 못하면 안 된다.
        return remembered.length() > ConnectorConnection.FIELDS_LENGTH ? column : remembered;
    }


    @Override
    public ConnectionFields convertToEntityAttribute(String column) {
        if (column == null || column.isBlank()) {
            return ConnectionFields.empty();
        }
        try {
            JsonNode root = MAPPER.readTree(column);
            return new ConnectionFields(texts(root.get(VALUES)), texts(root.get(SECRET_PREFIXES)), auth(root.get(AUTH)),
                numbers(root.get(FORMER_AGENTS)), root.hasNonNull(MADE_AGENT) ? root.get(MADE_AGENT).longValue() : null);
        } catch (JacksonException ex) {
            // 열의 원문에는 사용자가 넣은 값이 있으므로 예외에 싣지 않는다.
            throw new IllegalStateException("connector_connection.fields is not valid JSON");
        }
    }


    private static ConnectionAuth auth(JsonNode node) {
        if (node == null || node.isNull()) {
            return ConnectionAuth.MANUAL;
        }
        if ("manual".equals(node.path(METHOD).stringValue())) {
            return node.path(RECONNECT_REQUIRED).asBoolean(false) ? ConnectionAuth.MANUAL_RECONNECT : ConnectionAuth.MANUAL;
        }
        String provider = node.path(PROVIDER).stringValue();
        JsonNode reconnect = node.path(RECONNECT_REQUIRED);
        if (!"oauth".equals(node.path(METHOD).stringValue()) || provider == null || provider.isBlank() || !reconnect.isBoolean()) {
            throw new IllegalStateException("connector_connection.fields.auth has an unexpected shape");
        }
        return new ConnectionAuth(provider, reconnect.booleanValue());
    }


    private static List<Long> numbers(JsonNode node) {
        List<Long> result = new ArrayList<>();
        if (node == null || node.isNull()) {
            return result;
        }
        if (!node.isArray()) {
            throw new IllegalStateException("connector_connection.fields.formerAgents has an unexpected shape");
        }
        node.forEach(value -> result.add(value.longValue()));
        return result;
    }


    private static Map<String, String> texts(JsonNode node) {
        Map<String, String> result = new LinkedHashMap<>();
        if (node == null || node.isNull()) {
            return result;
        }
        if (!node.isObject()) {
            throw new IllegalStateException("connector_connection.fields has an unexpected shape");
        }
        for (Map.Entry<String, JsonNode> entry : node.properties()) {
            if (!entry.getValue().isString()) {
                throw new IllegalStateException("connector_connection.fields has an unexpected shape");
            }
            result.put(entry.getKey(), entry.getValue().asString());
        }
        return result;
    }
}
