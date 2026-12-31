package com.bifos.assistant.connector.connection.domain;

import java.util.List;
import java.util.Locale;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 플러그인이 {@code scheduled_write.target} 으로 선언한 인자의 번호가 예약에 저장한 번호와 같은지 본다
 * (docs/features/proactive/scheduled-write-permission/design.md 의 「정한 곳에만 쓰기」). 이름이나 내용은 보지 않는다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class TargetArgument {

    /** 같은 칸이 두 번 오면 플러그인이 어느 값을 읽는지 알 수 없어 읽지 않는다. */
    private static final JsonMapper JSON = JsonMapper.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build();


    /**
     * 그 호출의 번호가 저장한 번호와 글자 그대로 같은가. 저장한 번호가 없거나 인자를 읽지 못하면 거짓이다. {@code spreadsheet_id} 처럼 밑줄과 대소문자만 다른 칸이 함께 오면
     * 플러그인이 그 값을 쓸 수 있어 거짓이다.
     *
     * @param argument 번호가 든 인자의 이름
     * @param saved 예약에 저장한 번호. 없으면 null
     */
    public static boolean matches(String argsJson, String argument, String saved) {
        if (argsJson == null || saved == null) {
            return false;
        }
        try {
            JsonNode args = JSON.readTree(argsJson);
            List<String> named = args.propertyNames().stream().filter(name -> plain(name).equals(plain(argument))).toList();
            return named.equals(List.of(argument)) && args.get(argument).isString() && saved.equals(args.get(argument).stringValue());
        } catch (JacksonException ex) {
            return false;
        }
    }


    private static String plain(String name) {
        return name.replace("_", "").replace("-", "").toLowerCase(Locale.ROOT);
    }
}
