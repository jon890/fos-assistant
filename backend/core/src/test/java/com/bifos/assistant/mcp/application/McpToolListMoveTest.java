package com.bifos.assistant.mcp.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.orchestration.config.DelegationProperties;
import com.bifos.assistant.shared.config.LiveProperties;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * 도구 정의를 도구 곁으로 옮기기 전과 뒤의 도구 목록을 비교한다. 기준 파일은 옮기기 전 코드로 만들었다.
 *
 * <p>{@code Map.of} 의 칸 순서는 JVM 을 띄울 때마다 달라 칸은 이름순으로 맞추고, 도구의 순서와 배열의 순서는 그대로 비교한다.
 */
class McpToolListMoveTest {
    private static final JsonMapper JSON = JsonMapper.builder()
        .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS).enable(SerializationFeature.INDENT_OUTPUT).build();


    @Test
    @DisplayName("도구 정의를 옮기기 전과 뒤에 모델이 받는 도구 목록 JSON 이 순서까지 한 글자도 다르지 않다")
    void keepsToolListAsBeforeMove() throws IOException {
        String actual = JSON.writeValueAsString(Map.of(
            "plan_preview_off", tools(false, Duration.ZERO),
            "plan_preview_on", tools(true, Duration.ofMinutes(2))));

        assertThat(actual).isEqualTo(new ClassPathResource("mcp/tool-list-before-move.json").getContentAsString(StandardCharsets.UTF_8));
    }


    private static List<Map<String, Object>> tools(boolean planPreview, Duration delegateWait) {
        LiveProperties<DelegationProperties> properties = mock();
        when(properties.current()).thenReturn(new DelegationProperties(2, 4, 16, Duration.ofSeconds(30), 1000, Duration.ofSeconds(20), delegateWait,
            Duration.ofSeconds(30), 4, 20_000, planPreview));
        return TestToolCatalogs.catalog(properties).tools();
    }
}
