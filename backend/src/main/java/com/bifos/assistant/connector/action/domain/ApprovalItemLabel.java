package com.bifos.assistant.connector.action.domain;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 승인 묶음에서 한 건을 가리키는 이름이다. 대화의 묶음 카드(웹 {@code approval-group.tsx} 의 {@code itemLabel})가 보이는 글과 같다.
 *
 * <p>규칙은 웹 {@code approvalArgs} 의 위에 보이는 첫 인자 값이다. 인자가 JSON 객체일 때 키 순서대로 빈 값을 건너뛰고, 짧은 값(숫자, 불린,
 * 줄바꿈 없는 80자 이하 글)이 있으면 그 첫 값, 없으면 비지 않은 첫 값이다. 값 글은 문자열 그대로, 숫자와 불린은 글, 객체와 배열은 2칸
 * 들여쓴 JSON 이다. 키 순서와 숫자 글은 브라우저의 {@code JSON.parse} 와 {@code JSON.stringify} 를 따른다. 두 모듈은 같은 입력 표
 * {@code test/fixtures/approval-item-label.json} 으로 맞춘다.
 *
 * <p>인자는 카드가 받는 가린 값을 넘긴다. 가림은 Control Plane 이 한 번만 한다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class ApprovalItemLabel {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    /** 웹 {@code CORE_LENGTH} 와 같다 */
    private static final int CORE_LENGTH = 80;
    /** 브라우저가 객체 키 가운데 앞으로 모으는 배열 번호 꼴이다 */
    private static final Pattern INDEX_KEY = Pattern.compile("0|[1-9][0-9]{0,9}");
    private static final long INDEX_LIMIT = 4_294_967_295L;


    /** 객체로 읽히지 않거나 보일 값이 없으면 null 이다. 화면이 「N번째」 를 보인다. */
    public static String of(String argsJson) {
        if (argsJson == null) {
            return null;
        }
        JsonNode parsed;
        try {
            parsed = JSON.readTree(argsJson);
        } catch (JacksonException ex) {
            return null;
        }
        if (parsed == null || !parsed.isObject()) {
            return null;
        }
        JsonNode firstFilled = null;
        for (Map.Entry<String, JsonNode> entry : entries(parsed)) {
            JsonNode value = entry.getValue();
            if (empty(value)) {
                continue;
            }
            if (shortValue(value)) {
                return readable(value);
            }
            if (firstFilled == null) {
                firstFilled = value;
            }
        }
        return firstFilled == null ? null : readable(firstFilled);
    }


    /** 브라우저의 키 순서다. 배열 번호 꼴의 키가 작은 수부터 앞에 오고, 나머지는 적힌 순서다. */
    private static List<Map.Entry<String, JsonNode>> entries(JsonNode object) {
        List<Map.Entry<String, JsonNode>> ordered = new ArrayList<>(object.properties());
        ordered.sort(Comparator.comparingLong(entry -> indexOf(entry.getKey())));
        return ordered;
    }


    private static long indexOf(String key) {
        if (INDEX_KEY.matcher(key).matches()) {
            long index = Long.parseLong(key);
            if (index < INDEX_LIMIT) {
                return index;
            }
        }
        return INDEX_LIMIT;
    }


    private static boolean empty(JsonNode value) {
        if (value.isNull() || value.isString() && value.asString().isEmpty()) {
            return true;
        }
        return (value.isArray() || value.isObject()) && value.isEmpty();
    }


    private static boolean shortValue(JsonNode value) {
        if (value.isNumber() || value.isBoolean()) {
            return true;
        }
        if (!value.isString()) {
            return false;
        }
        String text = value.asString();
        return text.indexOf('\n') < 0 && text.indexOf('\r') < 0 && text.length() <= CORE_LENGTH;
    }


    private static String readable(JsonNode value) {
        if (value.isString()) {
            return value.asString();
        }
        if (value.isNumber()) {
            return number(value);
        }
        if (value.isBoolean()) {
            return value.asBoolean() ? "true" : "false";
        }
        StringBuilder out = new StringBuilder();
        write(value, "", out);
        return out.toString();
    }


    /** {@code JSON.stringify(value, null, 2)} 와 같은 글이다. */
    private static void write(JsonNode value, String indent, StringBuilder out) {
        if (value.isObject() || value.isArray()) {
            boolean object = value.isObject();
            if (value.isEmpty()) {
                out.append(object ? "{}" : "[]");
                return;
            }
            String inner = indent + "  ";
            out.append(object ? '{' : '[');
            boolean first = true;
            if (object) {
                for (Map.Entry<String, JsonNode> entry : entries(value)) {
                    out.append(first ? "\n" : ",\n").append(inner);
                    quote(entry.getKey(), out);
                    out.append(": ");
                    write(entry.getValue(), inner, out);
                    first = false;
                }
            } else {
                for (JsonNode item : value) {
                    out.append(first ? "\n" : ",\n").append(inner);
                    write(item, inner, out);
                    first = false;
                }
            }
            out.append('\n').append(indent).append(object ? '}' : ']');
        } else if (value.isString()) {
            quote(value.asString(), out);
        } else if (value.isNumber()) {
            out.append(number(value));
        } else if (value.isBoolean()) {
            out.append(value.asBoolean() ? "true" : "false");
        } else {
            out.append("null");
        }
    }


    /** 브라우저가 JSON 수를 읽어 글로 바꾼 꼴이다. 모든 수는 배정밀도로 읽힌다. */
    private static String number(JsonNode value) {
        double number = value.asDouble();
        if (number == 0) {
            return "0";
        }
        double magnitude = Math.abs(number);
        if (magnitude >= 1e21 || magnitude < 1e-6) {
            String[] parts = Double.toString(number).split("E");
            String mantissa = parts[0].endsWith(".0") ? parts[0].substring(0, parts[0].length() - 2) : parts[0];
            String exponent = parts.length > 1 ? parts[1] : "0";
            return mantissa + "e" + (exponent.startsWith("-") ? exponent : "+" + exponent);
        }
        return new BigDecimal(Double.toString(number)).stripTrailingZeros().toPlainString();
    }


    private static void quote(String text, StringBuilder out) {
        out.append('"');
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            switch (ch) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\b' -> out.append("\\b");
                case '\f' -> out.append("\\f");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> {
                    boolean loneSurrogate = Character.isHighSurrogate(ch)
                        ? i + 1 >= text.length() || !Character.isLowSurrogate(text.charAt(i + 1))
                        : Character.isLowSurrogate(ch) && (i == 0 || !Character.isHighSurrogate(text.charAt(i - 1)));
                    if (ch < 0x20 || loneSurrogate) {
                        out.append(String.format("\\u%04x", (int)ch));
                    } else {
                        out.append(ch);
                    }
                }
            }
        }
        out.append('"');
    }
}
