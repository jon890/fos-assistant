package com.bifos.assistant.mcp.toollist.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

class McpSessionIdTest {

    @Test
    @DisplayName("이 서버가 만든 세션 번호는 요청에서 그대로 다시 읽힌다")
    void readsCreatedId() {
        McpSessionId created = McpSessionId.create();

        assertThat(McpSessionId.read(created.value())).contains(created);
    }


    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "s-1", "00000000-0000-0000-0000-00000000000G", "00000000-0000-0000-0000-0000000000000"})
    @DisplayName("없거나 이 서버가 만든 꼴이 아닌 세션 번호는 읽지도 만들지도 않는다")
    void rejectsForeignShape(String header) {
        assertThat(McpSessionId.read(header)).isEmpty();
        assertThatIllegalArgumentException().isThrownBy(() -> new McpSessionId(header));
    }
}
