package com.bifos.assistant.browser.bankaccount.domain;

import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import tools.jackson.core.JacksonException;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.json.JsonMapper;

/**
 * 계좌 하나의 JSON 객체를 칸마다의 UTF-8 바이트로 읽는다. API 본문과 저장한 목록이 함께 쓴다. 번호를 글({@link String})로 만들지 않고, 예외에 본문 조각이나
 * 원인을 넣지 않는다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class AccountJson {

    static final JsonMapper JSON = JsonMapper.builder().build();


    /**
     * 본문 전체가 객체 하나인 JSON 을 읽는다. 받은 쪽이 다 쓴 뒤 {@link #wipe} 로 지운다.
     *
     * @throws IllegalArgumentException 모양이 틀리거나 모르는 칸, 글이 아닌 값, 같은 칸 두 번이 있을 때
     */
    public static Map<String, byte[]> read(byte[] body, Set<String> allowed) {
        Map<String, byte[]> fields = Map.of();
        try (JsonParser parser = JSON.createParser(body)) {
            require(parser.nextToken() == JsonToken.START_OBJECT);
            fields = object(parser, allowed);
            require(parser.nextToken() == null);
            return fields;
        } catch (JacksonException | IllegalArgumentException ex) {
            wipe(fields);
            throw invalid();
        }
    }


    /** 객체의 시작을 막 읽은 parser 에서 끝까지 읽는다. */
    static Map<String, byte[]> object(JsonParser parser, Set<String> allowed) {
        Map<String, byte[]> fields = new HashMap<>();
        try {
            JsonToken token;
            while ((token = parser.nextToken()) == JsonToken.PROPERTY_NAME) {
                String field = parser.currentName();
                require(allowed.contains(field) && !fields.containsKey(field) && parser.nextToken() == JsonToken.VALUE_STRING);
                fields.put(field, utf8(CharBuffer.wrap(parser.getStringCharacters(), parser.getStringOffset(), parser.getStringLength())));
            }
            require(token == JsonToken.END_OBJECT);
            return fields;
        } catch (JacksonException | CharacterCodingException | IllegalArgumentException ex) {
            wipe(fields);
            throw invalid();
        }
    }


    /** 모든 값을 0 으로 덮는다. */
    public static void wipe(Map<String, byte[]> fields) {
        fields.values().forEach(value -> Arrays.fill(value, (byte)0));
    }


    static void require(boolean condition) {
        if (!condition) {
            throw invalid();
        }
    }


    private static IllegalArgumentException invalid() {
        return new IllegalArgumentException("account json is invalid");
    }


    private static byte[] utf8(CharBuffer chars) throws CharacterCodingException {
        ByteBuffer encoded = StandardCharsets.UTF_8.newEncoder().encode(chars);
        byte[] value = new byte[encoded.remaining()];
        encoded.get(value);
        Arrays.fill(encoded.array(), (byte)0);
        return value;
    }
}
