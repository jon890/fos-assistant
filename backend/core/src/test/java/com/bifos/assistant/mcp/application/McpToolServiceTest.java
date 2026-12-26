package com.bifos.assistant.mcp.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class McpToolServiceTest {
    private final McpToolService tools = new McpToolService(mock(McpToolCatalog.class));


    @Test
    @DisplayName("호출 맥락 오류는 이유를 가리지 않는 한 가지 결과다")
    void callContextErrorIsOneResultRegardlessOfReason() {
        assertThat(tools.invalidContext())
            .isEqualTo(Map.of(
                "content",
                List.of(Map.of("type", "text", "text", "호출 맥락을 확인할 수 없습니다. 새 대화에서 다시 시도해 주세요.\n사용자에게 바로 알린다.")),
                "isError",
                true));
    }

}
