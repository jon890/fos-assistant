package com.bifos.assistant.mcp.application;

import com.bifos.assistant.orchestration.delegation.config.DelegationProperties;
import com.bifos.assistant.shared.config.LiveProperties;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * 비서가 {@code tools/list} 로 받는 도구 전체의 이름, 순서, 설명, 입력 스키마다. 등록하는 방식을 바꿔도 비서가 받는 글자는 그대로여야 한다.
 *
 * <p>객체의 칸 순서는 서버를 띄울 때마다 달라 이름순으로 맞춰 견준다. 도구의 글을 일부러 바꿨으면 실패할 때 쓴 파일로 기준값을 바꾼다.
 */
class McpToolListTest {
    private static final String EXPECTED = "mcp/tool-list.json";
    private static final Path ACTUAL = Path.of("build", "mcp-tool-list.json");
    private static final JsonMapper JSON = JsonMapper.builder().enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, SerializationFeature.INDENT_OUTPUT).build();


    @Test
    @DisplayName("비서가 받는 도구 목록의 이름과 순서, 설명, 입력 스키마가 기준값과 글자까지 같다")
    void keepsWhatTheAssistantReceives() throws IOException {
        var settings = new DelegationProperties(2, 4, 16, Duration.ofSeconds(30), 1000, Duration.ofSeconds(20), Duration.ZERO);

        String listed = JSON.writeValueAsString(TestToolCatalogs.catalog(LiveProperties.fixed(DelegationProperties.class, settings)).tools()) + "\n";

        Files.createDirectories(ACTUAL.getParent());
        Files.writeString(ACTUAL, listed);
        assertThat(listed).as("바뀐 목록은 " + ACTUAL + " 에 있다").isEqualTo(new ClassPathResource(EXPECTED).getContentAsString(StandardCharsets.UTF_8));
    }
}
