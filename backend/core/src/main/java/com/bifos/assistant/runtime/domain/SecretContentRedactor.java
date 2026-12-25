package com.bifos.assistant.runtime.domain;

import java.util.Map;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * 도구 내용 하나에 모든 경로가 함께 쓰는 규칙을 건다. JSON 으로 읽히면 칸마다, 아니면 글 전체에 건다. 글 하나에는 값의 모양({@link SecretTokenShapes})을 먼저
 * 보고 이름 붙은 값({@link SecretKeyNames})을 뒤에 본다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class SecretContentRedactor {
    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    private static final Pattern ASSIGNMENT = Pattern.compile("(?i)([\"']?[A-Za-z][A-Za-z0-9_-]*[\"']?\\s*[:=]\\s*)"
        + "(\"[^\"\\\\]*+(?:\\\\.[^\"\\\\]*+)*+\"|'[^'\\\\]*+(?:\\\\.[^'\\\\]*+)*+'|[^\\s,;}&]+)");

    static final Pattern AUTH_HEADER = Pattern.compile("(?im)\\b(authorization|cookie)\\s*[:=]\\s*[^\\r\\n]+");


    static String redactContent(String detail, Map<String, String> identifiers) {
        return redactContent(detail, identifiers, SecretKeyNames::isSecretKey);
    }


    private static String redactContent(String detail, Map<String, String> identifiers, Predicate<String> secretKey) {
        String stripped = detail.stripLeading();
        if (stripped.startsWith("{") || stripped.startsWith("[")) {
            try {
                return MAPPER.writeValueAsString(redactJson(MAPPER.readTree(detail), identifiers, secretKey));
            } catch (JacksonException ex) {
                // 손상된 JSON은 값 전체를 가린다. 파싱 예외와 원문은 저장하거나 기록하지 않는다.
                return ToolDetailRedactor.HIDDEN;
            }
        }
        return redactAssignments(SecretTokenShapes.redactText(detail, identifiers), secretKey);
    }


    static JsonNode redactJson(JsonNode node, Map<String, String> identifiers) {
        return redactJson(node, identifiers, SecretKeyNames::isSecretKey);
    }


    private static JsonNode redactJson(JsonNode node, Map<String, String> identifiers, Predicate<String> secretKey) {
        if (node.isObject()) {
            ObjectNode result = MAPPER.createObjectNode();
            node.properties().forEach(entry -> {
                JsonNode value = secretKey.test(entry.getKey())
                    ? MAPPER.getNodeFactory().stringNode(ToolDetailRedactor.HIDDEN)
                    : redactJson(entry.getValue(), identifiers, secretKey);
                result.set(SecretTokenShapes.redactText(entry.getKey(), identifiers), value);
            });
            return result;
        }
        if (node.isArray()) {
            ArrayNode result = MAPPER.createArrayNode();
            node.forEach(value -> result.add(redactJson(value, identifiers, secretKey)));
            return result;
        }
        if (node.isString()) {
            return MAPPER.getNodeFactory().stringNode(redactAssignments(SecretTokenShapes.redactText(node.asText(), identifiers), secretKey));
        }
        return node;
    }


    static String redactAssignments(String text) {
        return redactAssignments(text, SecretKeyNames::isSecretKey);
    }


    private static String redactAssignments(String text, Predicate<String> secretKey) {
        text = AUTH_HEADER.matcher(text).replaceAll(match -> match.group(1) + ": " + ToolDetailRedactor.HIDDEN);
        Matcher matcher = ASSIGNMENT.matcher(text);
        while (matcher.find()) {
            String key = matcher.group(1).replaceAll("[\"'\\s:=]", "");
            String value = matcher.group(2);
            boolean structuredValue = value.startsWith("{") || value.startsWith("[");
            boolean alreadyHidden = ToolDetailRedactor.HIDDEN.equals(value);
            if (secretKey.test(key) && structuredValue && !alreadyHidden) {
                return ToolDetailRedactor.HIDDEN;
            }
        }
        matcher.reset();
        return matcher.replaceAll(match -> {
            String prefix = match.group(1);
            String key = prefix.replaceAll("[\"'\\s:=]", "");
            return Matcher.quoteReplacement(secretKey.test(key) ? prefix + ToolDetailRedactor.HIDDEN : match.group());
        });
    }
}
