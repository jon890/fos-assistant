package com.bifos.assistant.hermes.application.dto;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** 외부 서비스가 보낸 오류 중 선언한 실행 결과에 실을 값이다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class ConnectorUpstreamError {
    private static final JsonMapper JSON = JsonMapper.builder().build();


    static String read(JsonNode value) {
        if (value == null || !value.isObject()) {
            return null;
        }
        ObjectNode found = JSON.createObjectNode();
        JsonNode code = value.path("code");
        if (code.isString() && code.stringValue().matches("[a-z0-9][a-z0-9-]{0,63}")) {
            found.set("code", code);
        }
        JsonNode message = value.path("message");
        if (message.isString()) {
            String clean = message.stringValue().replaceAll("[\\p{Cc}\\p{Cf}]", "");
            if (clean.codePointCount(0, clean.length()) <= 500) {
                found.put("message", clean);
            }
        }
        JsonNode data = value.path("data");
        if (data.isObject() && data.size() <= 8) {
            ObjectNode fields = JSON.createObjectNode();
            for (var field : data.properties()) {
                JsonNode item = field.getValue();
                if (shortText(field.getKey()) && (item.isBoolean() || item.isNumber()
                    || item.isString() && shortText(item.stringValue()))) {
                    fields.set(field.getKey(), item);
                }
            }
            if (!fields.isEmpty()) {
                found.set("data", fields);
            }
        }
        return found.isEmpty() ? null : found.toString();
    }


    static void write(ObjectNode target, String upstream) {
        if (upstream != null) {
            target.set("upstream", JSON.readTree(upstream));
        }
    }


    private static boolean shortText(String value) {
        return value.codePointCount(0, value.length()) <= 100;
    }
}
