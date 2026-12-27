package com.bifos.assistant.mcp.tool.memory.application;

import com.bifos.assistant.shared.domain.type.McpToolName;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import com.bifos.assistant.mcp.application.TestToolCatalogs;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.registry.application.McpToolRegistry;
import com.bifos.assistant.mcp.registry.domain.McpArgumentsRejected;
import com.bifos.assistant.mcp.tool.memory.domain.MemoryKindArguments;
import com.bifos.assistant.memory.domain.type.MemoryKind;
import java.util.Arrays;
import java.util.stream.Collectors;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

/** {@code memory_set_kinds} 의 정의와 인자 검사를 확인한다. 저장은 {@code backend/app} 의 같은 이름 테스트가 실제 HTTP 경계에서 본다. */
class McpMemoryKindsToolTest {
    private final JsonMapper json = JsonMapper.builder().build();
    private final McpToolRegistry registry = TestToolCatalogs.registryOf(new McpMemoryKindsTool(null, null));


    @Test
    @DisplayName("모델이 받는 종류의 목록과 설명, 개수 한도가 종류 enum 과 같다. 종류를 더하고 상수를 빠뜨리면 이 테스트가 막는다")
    void definitionFollowsKinds() {
        var kinds = TestToolCatalogs.definition(registry, McpToolName.MEMORY_SET_KINDS).inputSchema().properties().get(MemoryKindArguments.FIELD);

        assertThat(kinds.items().values()).containsExactlyElementsOf(Arrays.stream(MemoryKind.values()).map(MemoryKind::key).toList());
        assertThat(kinds.maxItems()).isEqualTo(MemoryKind.values().length);
        assertThat(kinds.description()).isEqualTo("커리어 문서의 종류. " + Arrays.stream(MemoryKind.values())
            .map(kind -> kind.key() + "=" + kind.label() + "(" + kind.holds() + ")").collect(Collectors.joining(", ")));
    }


    @ParameterizedTest
    @ValueSource(strings = {"{\"memory_id\":3}", "{\"memory_id\":3,\"kinds\":[\"career\",\"career\"]}", "{\"memory_id\":3,\"kinds\":[\"career\",\"hobby\"]}",
        "{\"memory_id\":\"3\",\"kinds\":[]}", "{\"memory_id\":3,\"kinds\":[],\"title\":\"제목\"}"})
    @DisplayName("종류를 빠뜨리거나 겹쳐 적거나 모르는 종류, 다른 칸을 주면 아무것도 바꾸지 않고 인자 오류로 거절한다")
    void rejectsMalformedArguments(String arguments) {
        assertThatThrownBy(() -> registry.call(McpToolName.MEMORY_SET_KINDS, mock(McpCaller.class), json.readTree(arguments)))
            .isInstanceOf(McpArgumentsRejected.class);
    }
}
