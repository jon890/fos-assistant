package com.bifos.assistant.connector.connection.domain;

import java.text.Normalizer;
import java.util.List;
import java.util.regex.Pattern;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import tools.jackson.core.JacksonException;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@code formula_free} 를 선언한 도구의 인자에 수식이 들었는지 본다(docs/features/connectors/connector-policy/flow.md 의 「도구 정책」).
 *
 * <p>표에 넣은 글이 {@code =}, {@code +}, {@code -} 로 시작하면 서비스가 수식으로 읽을 수 있고, 수식은 칸의 값을 밖으로 보낼 수 있다. 읽은 글에
 * 숨은 지시가 모델을 거쳐 들어오는 길이라 지시문에 맡기지 않고 서버가 거절한다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class FormulaCells {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    /** {@code -} 뒤에 와도 되는 것이다. 숫자와 전화번호, 소수점, 백분율에 쓰는 기호뿐이다. */
    private static final Pattern NEGATIVE_NUMBER = Pattern.compile("-[0-9 ().,%-]*");


    /**
     * 그 호출을 받아도 되는가. 가리킨 인자는 배열이고, 겹친 배열까지 모든 칸이 글, 수, 참거짓, 빈 값 가운데 하나여야 한다. 다른 인자까지 어디에도
     * 수식으로 읽힐 글이 없을 때만 참이다. 읽지 못하거나 모르는 모양이면 거짓이다.
     */
    public static boolean absent(String argsJson, String argument) {
        if (argsJson == null) {
            return false;
        }
        try {
            return JSON.convertValue(JSON.readTree(argsJson).path(argument), Object.class) instanceof List<?> rows && cells(rows)
                && plainTexts(argsJson);
        } catch (JacksonException ex) {
            return false;
        }
    }


    /** 겹친 배열까지 모든 칸이 글, 수, 참거짓, 빈 값 가운데 하나인가. */
    private static boolean cells(List<?> rows) {
        return rows.stream().allMatch(value -> switch (value) {
            case null -> true;
            case List<?> nested -> cells(nested);
            default -> value instanceof String || value instanceof Number || value instanceof Boolean;
        });
    }


    /** 인자 전체의 어느 깊이에도 수식으로 읽힐 글이 없는가. */
    private static boolean plainTexts(String argsJson) {
        try (JsonParser parser = JSON.createParser(argsJson)) {
            for (JsonToken token = parser.nextToken(); token != null; token = parser.nextToken()) {
                if (token == JsonToken.VALUE_STRING && formula(parser.getString())) {
                    return false;
                }
            }
            return true;
        }
    }


    /**
     * 수식으로 읽힐 수 있는 글인가. 앞의 빈칸과 보이지 않는 문자를 빼고 전각 문자를 반각으로 바꿔 본다. {@code =} 나 {@code +} 로 시작하면 수식이다.
     * 전화번호도 {@code +} 로 시작하면 계산돼 다른 수가 된다. {@code -} 로 시작하면 나머지가 수나 전화번호의 글자뿐일 때만 수식이 아니다.
     * 작은따옴표로 시작하는 글은 서비스가 글 그대로 둔다.
     */
    private static boolean formula(String text) {
        String shown = Normalizer.normalize(text, Normalizer.Form.NFKC).codePoints().dropWhile(FormulaCells::blank)
            .collect(StringBuilder::new, StringBuilder::appendCodePoint, StringBuilder::append).toString();
        return shown.startsWith("=") || shown.startsWith("+") || shown.startsWith("-") && !NEGATIVE_NUMBER.matcher(shown).matches();
    }


    private static boolean blank(int point) {
        int type = Character.getType(point);
        return Character.isWhitespace(point) || Character.isSpaceChar(point) || type == Character.CONTROL || type == Character.FORMAT;
    }
}
