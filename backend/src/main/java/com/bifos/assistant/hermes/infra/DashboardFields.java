package com.bifos.assistant.hermes.infra;

import com.bifos.assistant.hermes.application.port.DashboardCallFailed;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import tools.jackson.databind.JsonNode;

/** 대시보드 응답의 칸을 읽는다. 칸이 없거나 모양이 틀리면 그 칸 이름만 담은 {@link DashboardCallFailed} 다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class DashboardFields {

    static boolean requiredBoolean(JsonNode node, String field) {
        JsonNode value = node == null ? null : node.get(field);
        if (value == null || !value.isBoolean()) {
            throw DashboardCallFailed.malformed(field);
        }
        return value.asBoolean();
    }


    static boolean optionalBoolean(JsonNode node, String field, boolean fallback) {
        JsonNode value = node.get(field);
        // 칸이 있으면 필수 칸과 같게 읽는다. 불리언이 아니면 실패다.
        return value == null || value.isNull() ? fallback : requiredBoolean(node, field);
    }


    static void requireText(JsonNode node, String field, String expected) {
        if (!expected.equals(text(node, field))) {
            throw DashboardCallFailed.malformed(field);
        }
    }


    static String requiredText(JsonNode node, String field) {
        String value = text(node, field);
        if (value == null) {
            throw DashboardCallFailed.malformed(field);
        }
        return value;
    }


    static String text(JsonNode node, String field) {
        JsonNode value = node == null ? null : node.get(field);
        return value != null && value.isString() && !value.asString().isBlank() ? value.asString() : null;
    }
}
