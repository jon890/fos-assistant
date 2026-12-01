package com.bifos.assistant.connector.financial.application;

import static com.bifos.assistant.connector.financial.application.ConnectorExecutionSnapshot.keys;
import static com.bifos.assistant.connector.financial.application.ConnectorExecutionSnapshot.require;
import static com.bifos.assistant.connector.financial.application.ConnectorExecutionSnapshot.text;

import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 플러그인이 만든 카드의 모양과 실행 원문을 대조한다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class ConnectorPreparedDisplay {
    private static final JsonMapper JSON = JsonMapper.builder().build();


    static void summaryKeys(JsonNode summary, Set<String> required) {
        var names = new HashSet<>(summary.propertyNames());
        names.remove("display");
        require(names.equals(required));
    }


    static void validate(JsonNode display, JsonNode args) {
        keys(display, Set.of("title", "rows", "notices"));
        safeText(display.get("title"), 40);
        JsonNode rows = display.get("rows");
        JsonNode notices = display.get("notices");
        require(rows.isArray() && rows.size() <= 16 && notices.isArray() && notices.size() <= 4);
        for (JsonNode row : rows) {
            keys(row, row.has("ref") ? Set.of("label", "value", "ref") : Set.of("label", "value"));
            safeText(row.get("label"), 30);
            String value = safeText(row.get("value"), 100);
            if (row.has("ref")) {
                validateReference(value, safeText(row.get("ref"), 128), args);
            }
        }
        for (JsonNode notice : notices) {
            keys(notice, notice.has("consent") ? Set.of("tone", "text", "consent") : Set.of("tone", "text"));
            require(Set.of("info", "warning").contains(safeText(notice.get("tone"), 7)));
            safeText(notice.get("text"), 200);
            if (notice.has("consent")) {
                safeText(notice.get("consent"), 128);
            }
        }
        require(JSON.writeValueAsString(display).getBytes(StandardCharsets.UTF_8).length + separatorSpaces(display) <= 4096);
    }


    private static String safeText(JsonNode node, int maximum) {
        String value = text(node, 1, maximum);
        require(value.codePoints().noneMatch(code -> Character.getType(code) == Character.FORMAT));
        return value;
    }


    private static void validateReference(String value, String ref, JsonNode args) {
        JsonNode source = args;
        for (String key : ref.split("[.]", -1)) {
            require(!key.isEmpty() && source.isObject() && source.has(key));
            source = source.get(key);
        }
        require(source.isString());
        String original = source.stringValue();
        String suffix = " (" + original + ")";
        require(value.equals(original) || (value.length() > suffix.length() && value.endsWith(suffix)));
    }


    /** Python json.dumps 의 기본 쉼표와 콜론 뒤 공백을 센다. */
    private static int separatorSpaces(JsonNode node) {
        int count = Math.max(0, node.size() - 1);
        if (node.isObject()) {
            count += node.size();
        }
        for (JsonNode child : node) {
            count += separatorSpaces(child);
        }
        return count;
    }
}
