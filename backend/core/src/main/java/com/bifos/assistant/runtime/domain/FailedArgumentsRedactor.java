package com.bifos.assistant.runtime.domain;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectReader;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * 실패한 도구 호출의 인자를 칸과 글마다 가린다. 공통 규칙({@link SecretContentRedactor})보다 넓은 이름을 보고, 이름과 값을 따로 담은 쌍과 문자열 안 JSON 까지 다시
 * 읽는다. 주소, 계좌, 셸 명령의 값은 이 뒤에 {@link ToolDetailRedactor} 가 차례로 가린다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class FailedArgumentsRedactor {
    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    /** 실패한 인자의 문자열 안 JSON 을 다시 읽을 때 쓴다. 뒤에 남는 글이 있으면 JSON 이 아닌 글로 본다. */
    private static final ObjectReader STRICT_READER = MAPPER.readerFor(JsonNode.class)
        .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

    /** 실패한 인자에서 문자열 안 JSON 을 다시 읽는 깊이 상한이다. 두 번 인코딩한 글과 셸 명령 속 JSON 을 덮는다. */
    private static final int NESTED_DEPTH_LIMIT = 4;

    /** 이름과 값을 따로 담는 쌍({@code {"name":"Set-Cookie","value":"..."}})에서 이름을 담는 칸이다. */
    private static final Set<String> PAIR_NAME_KEYS = Set.of("name", "key", "header", "field");

    /** 이름과 값을 따로 담는 쌍에서 값을 담는 칸이다. */
    private static final Set<String> PAIR_VALUE_KEYS = Set.of("value", "val", "content");

    /**
     * 실패한 인자의 글에서 이름 붙은 값을 찾는다. {@link SecretContentRedactor} 의 규칙과 달리 값이 여는 중괄호나 대괄호면 그 한 글자에서 멈춰 안쪽 키를 따로 찾고,
     * 이름 뒤에서 줄을 넘지 않아 들여쓴 YAML 의 안쪽 줄을 따로 본다. 한글 칸 이름과 셸 글 속 역슬래시 따옴표로 감싼 이름과 값도 본다. 이름은 글자
     * 덩어리의 맨 앞에서만 시작하고 길이 상한을 둔다. 밑줄이나 숫자로 시작하는 이름({@code _authToken}, {@code 1password})은 그 접두까지
     * 이름으로 읽는다. 둘이 없으면 공백 없는 긴 글자 덩어리에서 모든 위치를 이름 시작으로 보고 끝까지 읽어 시간이 길이의
     * 제곱으로 는다. 상한보다 긴 이름은 이름으로 보지 않는다.
     */
    private static final Pattern FAILED_ASSIGNMENT = Pattern.compile(
        "(?i)((?:\\\\?[\"'])?(?<![\\p{L}\\p{N}_])[\\p{L}\\p{N}_][\\p{L}\\p{N}_-]{0,127}(?:\\\\?[\"'])?[ \\t]*[:=][ \\t]*)"
            + "(\\\\\"[^\"\\\\]*\\\\\"|\"[^\"\\\\]*+(?:\\\\.[^\"\\\\]*+)*+\"|'[^'\\\\]*+(?:\\\\.[^'\\\\]*+)*+'|[{\\[]|[^\\s,;}&{\\[]+)");


    /** 실패한 인자의 JSON 글을 가린다. JSON 으로 읽히지 않으면 통째로 가린다. */
    static String redactFailedContent(String argsJson) {
        Map<String, String> identifiers = new LinkedHashMap<>();
        String stripped = argsJson.stripLeading();
        if (!stripped.startsWith("{") && !stripped.startsWith("[")) {
            return redactFailedText(argsJson, identifiers, 0);
        }
        try {
            return MAPPER.writeValueAsString(redactFailedJson(MAPPER.readTree(argsJson), identifiers, 0));
        } catch (JacksonException ex) {
            // 손상된 JSON은 값 전체를 가린다. 파싱 예외와 원문은 저장하거나 기록하지 않는다.
            return ToolDetailRedactor.HIDDEN;
        }
    }


    /** 실패한 인자의 JSON 노드를 가린다. 이름과 값을 따로 담는 쌍은 이름이 비밀 이름이면 값을 가린다. */
    private static JsonNode redactFailedJson(JsonNode node, Map<String, String> identifiers, int depth) {
        if (node.isObject()) {
            boolean secretPair = node.properties().stream()
                .anyMatch(entry -> PAIR_NAME_KEYS.contains(entry.getKey().toLowerCase(Locale.ROOT))
                    && entry.getValue().isString()
                    && SecretKeyNames.isFailedSecretKey(entry.getValue().asString()));
            ObjectNode result = MAPPER.createObjectNode();
            node.properties().forEach(entry -> {
                String key = entry.getKey();
                boolean hide = SecretKeyNames.isFailedSecretKey(key) || secretPair && PAIR_VALUE_KEYS.contains(key.toLowerCase(Locale.ROOT));
                JsonNode value = hide
                    ? MAPPER.getNodeFactory().stringNode(ToolDetailRedactor.HIDDEN)
                    : redactFailedJson(entry.getValue(), identifiers, depth);
                result.set(SecretTokenShapes.redactText(key, identifiers), value);
            });
            return result;
        }
        if (node.isArray()) {
            ArrayNode result = MAPPER.createArrayNode();
            if (node.size() == 2 && node.get(0).isString() && SecretKeyNames.isFailedSecretKey(node.get(0).asString())) {
                // [["Authorization", "값"]] 처럼 이름과 값을 배열 두 칸에 담은 쌍이다.
                result.add(redactFailedJson(node.get(0), identifiers, depth));
                result.add(ToolDetailRedactor.HIDDEN);
                return result;
            }
            node.forEach(value -> result.add(redactFailedJson(value, identifiers, depth)));
            return result;
        }
        if (node.isString()) {
            return MAPPER.getNodeFactory().stringNode(redactFailedText(node.asString(), identifiers, depth));
        }
        return node;
    }


    /**
     * 실패한 인자의 글 하나를 가린다. 글이 JSON 객체, 배열, 문자열로 읽히면 다시 읽어 같은 규칙으로 가린 뒤 JSON 으로 쓴다. 두 번 인코딩한 글은
     * 문자열로 읽혀 한 겹 더 들어간다. 읽히지 않으면 토큰 모양과 이름 붙은 값을 찾는다.
     */
    private static String redactFailedText(String text, Map<String, String> identifiers, int depth) {
        String stripped = text.strip();
        if (depth < NESTED_DEPTH_LIMIT
            && (stripped.startsWith("{") || stripped.startsWith("[") || stripped.startsWith("\""))) {
            try {
                JsonNode nested = STRICT_READER.readValue(stripped);
                if (nested.isContainer() || nested.isString()) {
                    return MAPPER.writeValueAsString(redactFailedJson(nested, identifiers, depth + 1));
                }
            } catch (JacksonException ex) {
                // JSON 이 아닌 글이다. 아래에서 글로 본다.
            }
        }
        return redactFailedAssignments(SecretTokenShapes.redactText(text, identifiers), identifiers, depth);
    }


    /** 실패한 인자의 글에서 비밀 이름이 붙은 값을 가리고, 비밀이 아닌 이름의 따옴표 값은 안을 다시 본다. */
    private static String redactFailedAssignments(String text, Map<String, String> identifiers, int depth) {
        String headersMasked = SecretContentRedactor.AUTH_HEADER.matcher(text).replaceAll(match -> match.group(1) + ": " + ToolDetailRedactor.HIDDEN);
        Matcher matcher = FAILED_ASSIGNMENT.matcher(headersMasked);
        while (matcher.find()) {
            String value = matcher.group(2);
            if (SecretKeyNames.isFailedSecretKey(assignmentKey(matcher.group(1))) && ("{".equals(value) || "[".equals(value))) {
                return ToolDetailRedactor.HIDDEN;
            }
        }
        matcher.reset();
        return matcher.replaceAll(match -> {
            String prefix = match.group(1);
            if (SecretKeyNames.isFailedSecretKey(assignmentKey(prefix))) {
                return Matcher.quoteReplacement(prefix + ToolDetailRedactor.HIDDEN);
            }
            return Matcher.quoteReplacement(prefix + redactQuotedValue(match.group(2), identifiers, depth));
        });
    }


    /** 이름 붙은 값의 앞부분에서 칸 이름만 꺼낸다. */
    private static String assignmentKey(String prefix) {
        return prefix.replaceAll("[\"'\\s:=\\\\]", "");
    }


    /** 비밀이 아닌 이름의 따옴표 값 안을 다시 가린다. 큰따옴표 값은 JSON 문자열로 풀어 보고 다시 감싼다. */
    private static String redactQuotedValue(String value, Map<String, String> identifiers, int depth) {
        if (depth >= NESTED_DEPTH_LIMIT || value.length() < 2) {
            return value;
        }
        char quote = value.charAt(0);
        if (quote == '"' && value.endsWith("\"")) {
            try {
                JsonNode decoded = STRICT_READER.readValue(value);
                if (decoded.isString()) {
                    String inner = redactFailedText(decoded.asString(), identifiers, depth + 1);
                    return MAPPER.writeValueAsString(MAPPER.getNodeFactory().stringNode(inner));
                }
            } catch (JacksonException ex) {
                // JSON 문자열이 아니다. 따옴표 안을 그대로 본다.
            }
            return quote + redactFailedText(value.substring(1, value.length() - 1), identifiers, depth + 1) + quote;
        }
        if (quote == '\'' && value.endsWith("'")) {
            return quote + redactFailedText(value.substring(1, value.length() - 1), identifiers, depth + 1) + quote;
        }
        return value;
    }


    /**
     * 이미 문자열로 읽은 글의 첫 괄호가 자연스러운 안내 이름이고 뒤에 구조화된 값이 없을 때만 기존 글 가림을 쓴다.
     * 복잡한 구조, 인코딩한 값 또는 이름-값 쌍일 가능성이 있으면 원래 실패 인자 입구에서 보수적으로 판단하도록 null 을 돌려준다.
     */
    static String redactNaturalHeadingOrNull(String text) {
        String stripped = text.stripLeading();
        if (stripped.isEmpty() || stripped.charAt(0) != '[' && stripped.charAt(0) != '{') {
            return null;
        }
        int end = stripped.indexOf(stripped.charAt(0) == '[' ? ']' : '}');
        if (end <= 1) {
            return null;
        }
        String heading = stripped.substring(1, end);
        boolean hasLetter = false;
        for (int i = 0; i < heading.length();) {
            int ch = heading.codePointAt(i);
            if (!Character.isLetterOrDigit(ch) && ch != ' ' && ch != '-' && ch != '_') {
                return null;
            }
            hasLetter |= Character.isLetter(ch);
            i += Character.charCount(ch);
        }
        if (!hasLetter || SecretKeyNames.isFailedSecretKey(heading.strip())) {
            return null;
        }
        for (String word : heading.split("[ _-]+")) {
            String key = word.toLowerCase(Locale.ROOT);
            if (PAIR_NAME_KEYS.contains(key) || PAIR_VALUE_KEYS.contains(key) || SecretKeyNames.isFailedSecretKey(word)) {
                return null;
            }
        }
        String prose = stripped.substring(end + 1);
        if (hasAmbiguousStructure(prose)) {
            return null;
        }
        return redactFailedText(text, new LinkedHashMap<>(), 0);
    }


    /** 괄호 뒤에는 일반 글만 허용한다. 비밀 이름-값 쌍이나 인코딩된 구조를 읽지 못하면 원래 입구에서 가린다. */
    private static boolean hasAmbiguousStructure(String prose) {
        for (int i = 0; i < prose.length(); i++) {
            char ch = prose.charAt(i);
            if (ch == '[' || ch == ']' || ch == '{' || ch == '}' || ch == '"' || ch == '\'' || ch == '\\'
                || ch == '%' && i + 2 < prose.length() && Character.digit(prose.charAt(i + 1), 16) >= 0
                    && Character.digit(prose.charAt(i + 2), 16) >= 0) {
                return true;
            }
        }
        Matcher matcher = FAILED_ASSIGNMENT.matcher(prose);
        while (matcher.find()) {
            String key = assignmentKey(matcher.group(1)).toLowerCase(Locale.ROOT);
            if (PAIR_NAME_KEYS.contains(key) || PAIR_VALUE_KEYS.contains(key)) {
                return true;
            }
        }
        return false;
    }
}
