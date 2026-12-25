package com.bifos.assistant.mcp.registry.application;

import com.bifos.assistant.mcp.registry.domain.ToolOneOf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import com.bifos.assistant.mcp.registry.domain.ToolField;
import com.fasterxml.jackson.annotation.JsonValue;
import org.jspecify.annotations.Nullable;
import com.bifos.assistant.mcp.application.TestToolCatalogs;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.domain.McpToolRule;
import com.bifos.assistant.mcp.registry.application.dto.McpToolDefinition;
import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.mcp.registry.domain.McpArgumentsRejected;
import com.bifos.assistant.mcp.registry.domain.McpTool;
import com.bifos.assistant.mcp.registry.domain.McpToolBean;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

/** 도구를 등록하는 규칙과, 인자 record 하나로 만드는 스키마와 인자 검사가 어긋나지 않는지 확인한다(ADR-20261225 / mcp-tool-registry). */
class McpToolRegistryTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String ORDER = """
        {"title": " 견본 ", "size": "large", "items": [{"id": 1, "count": 2}, {"id": 2}], "due_day": "2026-12-25"}""";


    @Test
    @DisplayName("새 도구는 도구 클래스와 인자 record, 지시문 파일만으로 목록에 나오고 불린다")
    void addsToolWithThreeFiles() {
        McpToolRegistry registry = TestToolCatalogs.registryOf(new SampleOrderTool());

        McpToolDefinition definition = registry.definitions().getFirst();
        McpToolResult result = registry.call("sample_order", null, JSON.readTree(ORDER));

        assertThat(definition.name()).isEqualTo("sample_order");
        assertThat(definition.description()).isEqualTo("Take a sample order. 견본 주문을 받는다. 번호는 다시 쓰지 않는다.");
        assertThat(definition.rules()).containsExactly(McpToolRule.RETRYABLE);
        assertThat(result.error()).isFalse();
        assertThat(JSON.readTree(result.text())).isEqualTo(JSON.readTree("""
            {"title": "견본", "size": "large", "items": 2, "dueDay": "2026-12-25"}"""));
    }


    @Test
    @DisplayName("스키마에 필수 칸, enum 의 글자, 중첩 record, 길이와 개수 한도가 나온다")
    void buildsSchemaFromRecord() {
        McpToolDefinition definition = TestToolCatalogs.registryOf(new SampleOrderTool()).find("sample_order").orElseThrow();

        assertThat(JSON.readTree(JSON.writeValueAsString(definition.inputSchema()))).isEqualTo(JSON.readTree("""
            {"type": "object", "required": ["title", "size", "items"], "properties": {
              "title": {"type": "string", "description": "주문 제목", "minLength": 2, "maxLength": 5},
              "size": {"type": "string", "enum": ["small", "large"]},
              "items": {"type": "array", "maxItems": 2, "items": {"type": "object", "required": ["id"], "additionalProperties": false,
                "properties": {"id": {"type": "integer"}, "count": {"type": "integer"}}}},
              "due_day": {"type": "string"},
              "gift": {"type": "boolean"}}}"""));
    }


    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {
        "{\"size\": \"large\", \"items\": [{\"id\": 1}]}",
        "{\"title\": \"견\", \"size\": \"large\", \"items\": [{\"id\": 1}]}",
        "{\"title\": \"여섯 글자다\", \"size\": \"large\", \"items\": [{\"id\": 1}]}",
        "{\"title\": \"견본\", \"size\": \"LARGE\", \"items\": [{\"id\": 1}]}",
        "{\"title\": \"견본\", \"size\": \"large\", \"items\": [{\"id\": 1}, {\"id\": 2}, {\"id\": 3}]}",
        "{\"title\": \"견본\", \"size\": \"large\", \"items\": [{\"id\": \"1\"}]}",
        "{\"title\": \"견본\", \"size\": \"large\", \"items\": [{\"id\": 1, \"memo\": \"x\"}]}",
        "{\"title\": \"견본\", \"size\": \"large\", \"items\": [{\"id\": 1}], \"memo\": \"x\"}",
        "{\"title\": \"견본\", \"size\": \"large\", \"items\": [{\"id\": 1}], \"due_day\": \"내일\"}",
        "{\"title\": \"견본\", \"size\": \"large\", \"items\": []}"})
    @DisplayName("빠진 필수 칸, 한도 밖의 값, 모르는 값과 칸, 다른 타입, record 가 거절한 조합은 인자 오류다")
    void rejectsArguments(String arguments) {
        McpToolRegistry registry = TestToolCatalogs.registryOf(new SampleOrderTool());

        assertThatThrownBy(() -> registry.call("sample_order", null, JSON.readTree(arguments))).isInstanceOf(McpArgumentsRejected.class);
    }


    @Test
    @DisplayName("필수가 아닌 칸의 null 과 빈 글을 받기로 한 칸의 빈 글은 주지 않은 것으로 본다")
    void treatsNullAndBlankAsAbsent() {
        McpToolRegistry registry = TestToolCatalogs.registryOf(new SampleOrderTool());

        McpToolResult result = registry.call("sample_order", null, JSON.readTree("""
            {"title": "견본", "size": "small", "items": [{"id": 1}], "due_day": " ", "gift": null}"""));

        assertThat(JSON.readTree(result.text()).get("dueDay").isNull()).isTrue();
    }


    @Test
    @DisplayName("받은 그대로 넘기는 칸은 값 목록과 한도를 스키마에 알리되, 빈 글과 목록에 없는 글도 다듬지 않고 도구에 준다")
    void passesTextAsGiven() {
        record Arguments(@ToolField(values = {
            "on", "off"}, minLength = 1, asGiven = true) String state){
        }

        assertThat(JSON.readTree(JSON.writeValueAsString(ToolArguments.schemaOf(Arguments.class)))).isEqualTo(JSON.readTree("""
            {"type": "object", "required": ["state"], "properties": {"state": {"type": "string", "minLength": 1, "enum": ["on", "off"]}}}"""));
        for (String given : List.of("", " on ", "done")) {
            assertThat(ToolArguments.read(Arguments.class, JSON.createObjectNode().put("state", given))).isEqualTo(new Arguments(given));
        }
        assertThatThrownBy(() -> ToolArguments.read(Arguments.class, JSON.createObjectNode().put("state", 1))).isInstanceOf(McpArgumentsRejected.class);
    }


    @Test
    @DisplayName("정수의 최솟값은 스키마에 나오고 그보다 작으면 인자 오류이며, 대소문자를 가리지 않는 enum 은 큰 글자도 받는다")
    void limitsMinimumAndIgnoresCase() {
        record Arguments(@ToolField(min = 0) int offset, @ToolField(ignoreCase = true) SampleOrderArguments.Size size) {
        }

        assertThat(JSON.readTree(JSON.writeValueAsString(ToolArguments.schemaOf(Arguments.class))).at("/properties/offset"))
            .isEqualTo(JSON.readTree("{\"type\": \"integer\", \"minimum\": 0}"));
        assertThat(ToolArguments.read(Arguments.class, JSON.readTree("{\"offset\": 0, \"size\": \"LARGE\"}")))
            .isEqualTo(new Arguments(0, SampleOrderArguments.Size.LARGE));
        assertThatThrownBy(() -> ToolArguments.read(Arguments.class, JSON.readTree("{\"offset\": -1, \"size\": \"large\"}")))
            .isInstanceOf(McpArgumentsRejected.class);
    }


    @Test
    @DisplayName("하나만 받는 칸들은 스키마의 oneOf 로 나오고, 둘 다 주거나 하나도 주지 않으면 인자 오류다")
    void acceptsExactlyOneOf() {
        assertThat(JSON.readTree(JSON.writeValueAsString(ToolArguments.schemaOf(EitherArguments.class)))).isEqualTo(JSON.readTree("""
            {"type": "object", "required": [], "properties": {"site": {"type": "string"}, "topic": {"type": "string"}},
             "oneOf": [{"required": ["site"]}, {"required": ["topic"]}]}"""));
        assertThat(ToolArguments.read(EitherArguments.class, JSON.readTree("{\"site\": \"가\", \"topic\": null}"))).isEqualTo(new EitherArguments("가", null));
        for (String rejected : List.of("{}", "{\"site\": \"가\", \"topic\": \"나\"}")) {
            assertThatThrownBy(() -> ToolArguments.read(EitherArguments.class, JSON.readTree(rejected))).as(rejected).isInstanceOf(McpArgumentsRejected.class);
        }
        assertThatThrownBy(() -> ToolArguments.schemaOf(WrongChoice.class)).isInstanceOf(IllegalStateException.class).hasMessageContaining("ToolOneOf");
    }


    @Test
    @DisplayName("값 목록을 받은 그대로 넘기는 표시 없이 쓰면 시작하지 않는다")
    void refusesValuesWithoutAsGiven() {
        record Arguments(@ToolField(values = "on") String state) {
        }

        assertThatThrownBy(() -> ToolArguments.schemaOf(Arguments.class)).isInstanceOf(IllegalStateException.class).hasMessageContaining("asGiven");
    }


    @Test
    @DisplayName("이름이 겹치면 시작하지 않는다")
    void refusesDuplicateName() {
        assertThatThrownBy(() -> TestToolCatalogs.registryOf(new SampleOrderTool(), new SampleOrderTool()))
            .isInstanceOf(IllegalStateException.class).hasMessageContaining("도구 이름이 겹친다: sample_order");
    }


    @Test
    @DisplayName("지시문 파일이 없으면 시작하지 않고 찾은 자리를 알린다")
    void refusesMissingInstructions() {
        assertThatThrownBy(() -> TestToolCatalogs.registryOf(new NoInstructions()))
            .isInstanceOf(IllegalStateException.class).hasMessageContaining("mcp/tools/sample_missing.md");
    }


    @Test
    @DisplayName("지시문에 채우지 않은 자리가 남으면 시작하지 않고 그 자리를 알린다")
    void refusesUnfilledPlaceholder() {
        assertThatThrownBy(() -> TestToolCatalogs.registryOf(new Placeholder()))
            .isInstanceOf(IllegalStateException.class).hasMessageContaining("{sampleMax}");
    }


    @Test
    @DisplayName("Map 을 받거나 돌려주는 메서드, 요청자를 받지 않는 메서드, Map 칸이 있는 인자는 시작하지 않는다")
    void refusesWrongMethodShape() {
        for (Object tool : List.of(new MapResult(), new MapArguments(), new NoCaller())) {
            assertThatThrownBy(() -> TestToolCatalogs.registryOf(tool))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("도구 메서드는 public 이고");
        }
        assertThatThrownBy(() -> TestToolCatalogs.registryOf(new MapField()))
            .isInstanceOf(IllegalStateException.class).hasMessageContaining("도구 인자로 쓸 수 없는 타입이다");
    }


    @ToolOneOf({"site", "topic"})
    private record EitherArguments(@Nullable String site, @Nullable String topic) {
    }

    /** 하나만 받는 칸이 필수다. */
    @ToolOneOf("site")
    private record WrongChoice(String site) {
    }

    /** 도구 클래스와 인자 record, 지시문 파일만으로 더한 견본 도구다. 테스트 클래스 밖에 두면 app 테스트의 bean 검색에 잡혀 실제 도구 목록에 섞인다. */
    @McpToolBean
    public static class SampleOrderTool {

        @McpTool(name = "sample_order", order = 20, lead = "Take a sample order.", rules = McpToolRule.RETRYABLE)
        public McpToolResult order(McpCaller caller, SampleOrderArguments arguments) {
            return McpToolResult.json(new Taken(arguments.title(), arguments.size(), arguments.items().size(), arguments.dueDay()));
        }


        record Taken(String title, SampleOrderArguments.Size size, int items, LocalDate dueDay) {
        }
    }

    /** 등록부 테스트의 견본 도구가 받는 인자다. 지원하는 칸의 모양을 하나씩 갖는다. */
    record SampleOrderArguments(
        @ToolField(value = "주문 제목", minLength = 2, maxLength = 5) String title,
        Size size,
        @ToolField(maxItems = 2) List<Item> items,
        @ToolField(name = "due_day", blankAsAbsent = true) @Nullable LocalDate dueDay,
        @Nullable Boolean gift) {

        SampleOrderArguments {
            if (items.isEmpty()) {
                throw new McpArgumentsRejected();
            }
        }


        enum Size {
            SMALL("small"),
            LARGE("large");


            private final String wire;


            Size(String wire) {
                this.wire = wire;
            }


            @JsonValue
            String wire() {
                return wire;
            }
        }

        record Item(long id, @Nullable Integer count) {
        }
    }

    @McpToolBean
    public static class NoInstructions {
        @McpTool(name = "sample_missing", order = 1, lead = "Sample.")
        public McpToolResult call(McpCaller caller) {
            return null;
        }
    }

    @McpToolBean
    public static class Placeholder {
        @McpTool(name = "sample_placeholder", order = 1, lead = "Sample.")
        public McpToolResult call(McpCaller caller) {
            return null;
        }
    }

    @McpToolBean
    public static class MapResult {
        @McpTool(name = "sample_order", order = 1, lead = "Sample.")
        public Map<String, Object> call(McpCaller caller) {
            return Map.of();
        }
    }

    @McpToolBean
    public static class MapArguments {
        @McpTool(name = "sample_order", order = 1, lead = "Sample.")
        public McpToolResult call(McpCaller caller, Map<String, Object> arguments) {
            return null;
        }
    }

    @McpToolBean
    public static class NoCaller {
        @McpTool(name = "sample_order", order = 1, lead = "Sample.")
        public McpToolResult call(SampleOrderArguments arguments) {
            return null;
        }
    }

    @McpToolBean
    public static class MapField {
        public record Arguments(Map<String, Object> values) {
        }


        @McpTool(name = "sample_order", order = 1, lead = "Sample.")
        public McpToolResult call(McpCaller caller, Arguments arguments) {
            return null;
        }
    }
}
