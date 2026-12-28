package com.bifos.assistant.connector.connection.domain;

import java.util.List;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * 플러그인이 {@code formula_free} 로 가리킨 인자에 수식이 들었는지 본다(docs/features/connectors/connector-policy/flow.md 의 「도구 정책」).
 *
 * <p>표에 넣은 글이 {@code =} 로 시작하면 서비스가 수식으로 읽을 수 있고, 수식은 칸의 값을 밖으로 보낼 수 있다. 읽은 글에 숨은 지시가 모델을
 * 거쳐 들어오는 길이라 지시문에 맡기지 않고 서버가 거절한다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class FormulaCells {
    private static final JsonMapper JSON = JsonMapper.builder().build();


    /**
     * 그 인자를 받아도 되는가. 배열이고, 겹친 배열까지 모든 칸이 글, 수, 참거짓, 빈 값 가운데 하나이고, 수식으로 시작하는 글이 없을 때만 참이다.
     * 읽지 못하거나 모르는 모양이면 거짓이다.
     */
    public static boolean absent(String argsJson, String argument) {
        if (argsJson == null) {
            return false;
        }
        try {
            return JSON.convertValue(JSON.readTree(argsJson).path(argument), Object.class) instanceof List<?> rows && plain(rows);
        } catch (JacksonException ex) {
            return false;
        }
    }


    private static boolean plain(Object value) {
        return switch (value) {
            case null -> true;
            case List<?> cells -> cells.stream().allMatch(FormulaCells::plain);
            case String text -> !startsFormula(text);
            default -> value instanceof Number || value instanceof Boolean;
        };
    }


    /** 앞의 빈칸과 보이지 않는 문자를 뺀 첫 글자가 {@code =} 인가. 서비스가 앞 빈칸을 떼고 읽어도 막히게 한다. */
    private static boolean startsFormula(String text) {
        return text.codePoints().dropWhile(FormulaCells::blank).findFirst().orElse(0) == '=';
    }


    private static boolean blank(int point) {
        int type = Character.getType(point);
        return Character.isWhitespace(point) || Character.isSpaceChar(point) || type == Character.CONTROL || type == Character.FORMAT;
    }
}
