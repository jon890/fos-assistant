package com.bifos.assistant.hermes.domain;

import java.util.Arrays;
import java.util.Optional;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.experimental.Accessors;

/** 플러그인의 MCP 서버에 붙는 방식이다. 카탈로그의 {@code transport} 칸에서 읽는다. */
@Getter
@Accessors(fluent = true)
@RequiredArgsConstructor
public enum ConnectorTransport {
    LOCAL("stdio"),
    REMOTE("http");


    private final String word;


    /** 모르는 방식과 null 은 빈 값이다. */
    public static Optional<ConnectorTransport> fromWord(String word) {
        return Arrays.stream(values()).filter(value -> value.word.equals(word)).findFirst();
    }
}
