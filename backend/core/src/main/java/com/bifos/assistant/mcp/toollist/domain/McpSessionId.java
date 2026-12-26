package com.bifos.assistant.mcp.toollist.domain;

import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

/** {@code initialize} 응답의 {@code Mcp-Session-Id} 로 주고 그 뒤의 요청이 돌려보내는 연결의 식별자다. 만들기와 꼴의 검사를 함께 갖는다. */
public record McpSessionId(String value) {

    private static final Pattern SHAPE = Pattern.compile("[0-9a-f-]{36}");


    public McpSessionId {
        if (!shaped(value)) {
            throw new IllegalArgumentException("not a session id issued by this server");
        }
    }


    /** 새 연결의 식별자를 만든다. */
    public static McpSessionId create() {
        return new McpSessionId(UUID.randomUUID().toString());
    }


    /** 요청이 보낸 값을 읽는다. 없거나 이 서버가 만든 꼴이 아니면 빈 값이다. */
    public static Optional<McpSessionId> read(String header) {
        return shaped(header) ? Optional.of(new McpSessionId(header)) : Optional.empty();
    }


    private static boolean shaped(String value) {
        return value != null && SHAPE.matcher(value).matches();
    }
}
