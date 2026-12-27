package com.bifos.assistant.mcp.application;

import com.bifos.assistant.orchestration.delegation.config.DelegationProperties;
import com.bifos.assistant.shared.config.LiveProperties;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * 비서가 {@code tools/list} 로 받는 도구의 이름과 순서다. 기준값 {@code tool-names.txt} 는 한 줄에 이름 하나이고, 도구 이름을 보는 저장소 테스트도 읽는다.
 *
 * <p>설명과 입력 스키마는 도구의 글을 고칠 때마다 바뀌므로 기준값에 두지 않는다.
 */
class McpToolListTest {
    private static final String EXPECTED = "mcp/tool-names.txt";


    @Test
    @DisplayName("비서가 받는 도구 목록의 이름과 순서가 기준값과 같다")
    void keepsNamesAndOrder() throws IOException {
        var settings = new DelegationProperties(2, 4, 16, Duration.ofSeconds(30), 1000, Duration.ofSeconds(20), Duration.ZERO);

        var names = TestToolCatalogs.catalog(LiveProperties.fixed(DelegationProperties.class, settings)).tools().stream().map(tool -> (String)tool.get("name")).toList();

        assertThat(names).as("도구를 더하거나 빼거나 옮겼으면 src/test/resources/" + EXPECTED + " 를 같은 순서로 고친다")
            .containsExactlyElementsOf(new ClassPathResource(EXPECTED).getContentAsString(StandardCharsets.UTF_8).lines().toList());
    }
}
