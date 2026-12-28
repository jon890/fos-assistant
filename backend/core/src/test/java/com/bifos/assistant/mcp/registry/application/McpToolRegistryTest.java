package com.bifos.assistant.mcp.registry.application;

import com.bifos.assistant.mcp.tool.delegate.application.service.McpAgentDelegateStepsTool;
import com.bifos.assistant.mcp.tool.delegate.application.service.McpAgentStopTool;
import com.bifos.assistant.mcp.tool.delegate.application.support.DelegationCalls;
import com.bifos.assistant.mcp.tool.task.application.dto.TaskToolInput;
import com.bifos.assistant.mcp.tool.task.application.service.McpTaskUpdateTool;
import com.bifos.assistant.shared.domain.type.McpToolName;
import com.bifos.assistant.mcp.registry.domain.ToolOneOf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.LocalDate;
import com.bifos.assistant.mcp.registry.domain.ToolBody;
import com.bifos.assistant.mcp.registry.domain.ToolField;
import com.fasterxml.jackson.annotation.JsonValue;
import org.jspecify.annotations.Nullable;
import com.bifos.assistant.instruction.application.InstructionSets;
import com.bifos.assistant.instruction.domain.InstructionCatalog;
import com.bifos.assistant.instruction.domain.InstructionDeclaration;
import com.bifos.assistant.instruction.domain.InstructionSet;
import com.bifos.assistant.instruction.domain.ToolInstructions;
import com.bifos.assistant.mcp.application.TestToolCatalogs;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.domain.McpToolRule;
import com.bifos.assistant.mcp.registry.application.dto.McpToolDefinition;
import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.mcp.registry.application.dto.ToolVariant;
import com.bifos.assistant.mcp.registry.application.port.McpTool;
import com.bifos.assistant.mcp.registry.application.port.VariableTools;
import com.bifos.assistant.mcp.registry.domain.McpArgumentsRejected;
import com.bifos.assistant.mcp.registry.domain.McpToolMethod;
import com.bifos.assistant.mcp.registry.domain.McpToolBean;
import com.bifos.assistant.mcp.registry.domain.NoArguments;
import com.bifos.assistant.mcp.tool.conversation.application.service.McpConversationSearchTool;
import com.bifos.assistant.mcp.tool.conversation.application.support.PastConversationCalls;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** 도구를 등록하는 규칙과, 인자 record 하나로 만드는 스키마와 인자 검사가 어긋나지 않는지 확인한다(ADR-20261225 / mcp-tool-registry). */
class McpToolRegistryTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String ORDER = """
        {"title": " 견본 ", "size": "large", "items": [{"id": 1, "count": 2}, {"id": 2}], "due_day": "2026-12-25"}""";


    @Test
    @DisplayName("중첩 인자 오류는 목록의 순서와 틀린 칸의 이름을 알려 주고 입력값을 되돌려 주지 않는다")
    void explainsNestedArgumentErrorsWithoutValues() {
        assertArgumentDetail(ORDER.replace("\"id\": 2", "\"id\": 2, \"known\": \"private-value\""),
            "items[1] 에 없는 칸입니다. known");
        assertArgumentDetail(ORDER.replace("\"id\": 2", "\"count\": 2"), "빠진 칸입니다. items[1].id");
        assertArgumentDetail(ORDER.replace("\"id\": 2", "\"id\": \"private-value\""), "items[1].id 칸은 정수여야 합니다.");
    }


    @Test
    @DisplayName("정한 글자와 길이를 벗어난 칸 이름과 그 값은 오류 안내에 넣지 않는다")
    void masksUnknownArgumentNames() {
        for (String name : List.of("개인 정보", "private key", "private\nkey", "x".repeat(65))) {
            var arguments = JSON.readTree(ORDER);
            var item = (ObjectNode)arguments.path("items").path(1);
            item.put(name, "private-value");
            assertArgumentDetail(arguments.toString(), "items[1] 에 없는 칸입니다. 이름을 알 수 없는 칸");
        }
    }


    @Test
    @DisplayName("필수 칸의 null은 값을 채우고 선택 칸의 null은 칸을 빼라는 안내대로 고치면 인자를 받는다")
    void guidesRetryAfterNullFields() {
        record Arguments(String title, @ToolField(nulls = ToolField.Nulls.REJECTED) @Nullable String note) {
        }

        var arguments = (ObjectNode)JSON.readTree("{\"title\":null,\"note\":null}");
        assertThatThrownBy(() -> ToolArguments.read(Arguments.class, arguments))
            .isInstanceOfSatisfying(McpArgumentsRejected.class, rejected -> assertThat(rejected.guide().text()).contains("title 칸은 필수입니다. 값을 채워 주세요."));

        arguments.put("title", "견본");
        assertThatThrownBy(() -> ToolArguments.read(Arguments.class, arguments))
            .isInstanceOfSatisfying(McpArgumentsRejected.class, rejected -> assertThat(rejected.guide().text()).contains("note 칸은 null을 받지 않습니다. 이 칸을 빼 주세요."));

        arguments.remove("note");
        assertThat(ToolArguments.read(Arguments.class, arguments)).isEqualTo(new Arguments("견본", null));
    }


    private static void assertArgumentDetail(String arguments, String detail) {
        assertThatThrownBy(() -> ToolArguments.read(SampleOrderArguments.class, JSON.readTree(arguments)))
            .isInstanceOfSatisfying(McpArgumentsRejected.class, rejected -> {
                assertThat(rejected.reason()).isEqualTo(McpArgumentsRejected.MALFORMED_REASON);
                assertThat(rejected.getMessage()).isEqualTo(McpArgumentsRejected.MALFORMED_REASON);
                assertThat(rejected.guide().text()).isEqualTo(
                    "인자 형식이 올바르지 않습니다.\n" + detail + "\n다음 방법: 도구 설명의 인자 형식에 맞게 고쳐 다시 부른다");
            });
    }


    @Test
    @DisplayName("새 도구는 도구 클래스와 인자 record, 지시문 파일만으로 목록에 나오고 불린다")
    void addsToolWithThreeFiles() {
        McpToolRegistry registry = TestToolCatalogs.registryOf(new SampleOrderTool());

        McpToolDefinition definition = registry.definitions().getFirst();
        McpToolResult result = registry.call(McpToolName.ACCOUNT_SAVE, null, JSON.readTree(ORDER));

        assertThat(definition.name()).isEqualTo(McpToolName.ACCOUNT_SAVE);
        assertThat(definition.description()).isEqualTo("Take a sample order. 견본 주문을 받는다. 번호는 다시 쓰지 않는다.");
        assertThat(definition.rules()).containsExactly(McpToolRule.RETRYABLE);
        assertThat(result.error()).isFalse();
        assertThat(JSON.readTree(result.text())).isEqualTo(JSON.readTree("""
            {"title": "견본", "size": "large", "items": 2, "dueDay": "2026-12-25"}"""));
    }


    @Test
    @DisplayName("스키마에 필수 칸, enum 의 글자, 중첩 record, 길이와 개수 한도가 나온다")
    void buildsSchemaFromRecord() {
        McpToolDefinition definition = TestToolCatalogs.definition(TestToolCatalogs.registryOf(new SampleOrderTool()), McpToolName.ACCOUNT_SAVE);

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

        assertThatThrownBy(() -> registry.call(McpToolName.ACCOUNT_SAVE, null, JSON.readTree(arguments))).isInstanceOf(McpArgumentsRejected.class);
    }


    @Test
    @DisplayName("필수가 아닌 칸의 null 과 빈 글을 받기로 한 칸의 빈 글은 주지 않은 것으로 본다")
    void treatsNullAndBlankAsAbsent() {
        McpToolRegistry registry = TestToolCatalogs.registryOf(new SampleOrderTool());

        McpToolResult result = registry.call(McpToolName.ACCOUNT_SAVE, null, JSON.readTree("""
            {"title": "견본", "size": "small", "items": [{"id": 1}], "due_day": " ", "gift": null}"""));

        assertThat(JSON.readTree(result.text()).get("dueDay").isNull()).isTrue();
    }


    @Test
    @DisplayName("받은 그대로 넘기는 칸은 값 목록과 한도를 스키마에 알리되, 빈 글과 목록에 없는 글도 다듬지 않고 도구에 준다")
    void passesTextAsGiven() {
        record Arguments(@ToolField(values = {
            "on", "off"}, minLength = 1, asGiven = true) String state){
        }

        assertThat(JSON.readTree(JSON.writeValueAsString(ToolArguments.schemaOf(Arguments.class, "sample_note")))).isEqualTo(JSON.readTree("""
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

        assertThat(JSON.readTree(JSON.writeValueAsString(ToolArguments.schemaOf(Arguments.class, "sample_note"))).at("/properties/offset"))
            .isEqualTo(JSON.readTree("{\"type\": \"integer\", \"minimum\": 0}"));
        assertThat(ToolArguments.read(Arguments.class, JSON.readTree("{\"offset\": 0, \"size\": \"LARGE\"}")))
            .isEqualTo(new Arguments(0, SampleOrderArguments.Size.LARGE));
        assertThatThrownBy(() -> ToolArguments.read(Arguments.class, JSON.readTree("{\"offset\": -1, \"size\": \"large\"}")))
            .isInstanceOf(McpArgumentsRejected.class);
    }


    @Test
    @DisplayName("하나만 받는 칸들은 스키마의 oneOf 로 나오고, 둘 다 주거나 하나도 주지 않으면 인자 오류다")
    void acceptsExactlyOneOf() {
        assertThat(JSON.readTree(JSON.writeValueAsString(ToolArguments.schemaOf(EitherArguments.class, "sample_note")))).isEqualTo(JSON.readTree("""
            {"type": "object", "properties": {"site": {"type": "string"}, "topic": {"type": "string"}},
             "oneOf": [{"required": ["site"]}, {"required": ["topic"]}]}"""));
        assertThat(ToolArguments.read(EitherArguments.class, JSON.readTree("{\"site\": \"가\", \"topic\": null}"))).isEqualTo(new EitherArguments("가", null));
        for (String rejected : List.of("{}", "{\"site\": \"가\", \"topic\": \"나\"}")) {
            assertThatThrownBy(() -> ToolArguments.read(EitherArguments.class, JSON.readTree(rejected))).as(rejected).isInstanceOf(McpArgumentsRejected.class);
        }
        assertThatThrownBy(() -> ToolArguments.schemaOf(WrongChoice.class, "sample_note")).isInstanceOf(IllegalStateException.class).hasMessageContaining("ToolOneOf");
    }


    @Test
    @DisplayName("함께 주는 칸의 묶음은 한 묶음만 온전히 받고, 다른 묶음의 칸이 하나라도 섞이면 인자 오류다")
    void acceptsExactlyOneGroup() {
        assertThat(JSON.readTree(JSON.writeValueAsString(ToolArguments.schemaOf(GroupArguments.class, "sample_note"))).path("oneOf")).isEqualTo(JSON.readTree("""
            [{"required": ["fresh"], "not": {"anyOf": [{"required": ["old"]}, {"required": ["revision"]}]}},
             {"required": ["old", "revision"], "not": {"required": ["fresh"]}}]"""));
        assertThat(ToolArguments.read(GroupArguments.class, JSON.readTree("{\"old\": \"가\", \"revision\": 1}"))).isEqualTo(new GroupArguments(null, "가", 1L));
        for (String rejected : List.of("{}", "{\"old\": \"가\"}", "{\"fresh\": \"가\", \"revision\": 1}", "{\"fresh\": \"가\", \"old\": \"나\", \"revision\": 1}")) {
            assertThatThrownBy(() -> ToolArguments.read(GroupArguments.class, JSON.readTree(rejected))).as(rejected).isInstanceOf(McpArgumentsRejected.class);
        }
    }


    @Test
    @DisplayName("정규식과 최댓값, UUID, 파일에 둔 본문 스키마가 목록에 나오고 어긋난 값은 인자 오류다")
    void limitsPatternMaximumUuidAndBody() {
        UUID id = UUID.fromString("0f0e0d0c-0b0a-4908-8706-050403020100");
        JsonNode properties = JSON.readTree(JSON.writeValueAsString(ToolArguments.schemaOf(StrictArguments.class, "sample_note"))).path("properties");
        assertThat(properties).isEqualTo(JSON.readTree("""
            {"asset": {"type": "string", "pattern": "^[1-9]+$"}, "id": {"type": "string", "format": "uuid"},
             "limit": {"type": ["integer", "null"], "minimum": 1, "maximum": 30}, "page": {"type": "integer"},
             "note": {"type": "object", "required": ["text"], "properties": {"text": {"type": "string"}}}}"""));

        String valid = "{\"asset\": \"12\", \"id\": \"" + id + "\", \"limit\": null, \"note\": {\"text\": \"가\"}}";
        assertThat(ToolArguments.read(StrictArguments.class, JSON.readTree(valid)))
            .isEqualTo(new StrictArguments("12", id, null, null, JSON.readTree("{\"text\": \"가\"}")));
        for (String rejected : List.of(valid.replace("\"12\"", "\"12 \""), valid.replace("\"12\"", "\"12\\n\""), valid.replace(id.toString(), "1-1-1-1-1"),
            valid.replace("\"limit\": null", "\"limit\": 31"), valid.replace("\"limit\"", "\"page\""), valid.replace("{\"text\": \"가\"}", "null"))) {
            assertThatThrownBy(() -> ToolArguments.read(StrictArguments.class, JSON.readTree(rejected))).as(rejected).isInstanceOf(McpArgumentsRejected.class);
        }
    }


    @Test
    @DisplayName("인자 전체를 받는 record 는 파일의 스키마를 그대로 알리고, null 을 준 칸도 받은 그대로 갖는다")
    void passesWholeBody() {
        assertThat(JSON.readTree(JSON.writeValueAsString(ToolArguments.schemaOf(BodyArguments.class, "sample_note")))).isEqualTo(JSON.readTree("""
            {"type": "object", "required": ["text"], "properties": {"text": {"type": "string"}}}"""));
        JsonNode given = JSON.readTree("{\"text\": null}");
        assertThat(ToolArguments.read(BodyArguments.class, given)).isEqualTo(new BodyArguments(given));
        assertThatThrownBy(() -> ToolArguments.read(BodyArguments.class, JSON.readTree("[]"))).isInstanceOf(McpArgumentsRejected.class);
        assertThatThrownBy(() -> ToolArguments.schemaOf(WrongBody.class, "sample_note")).isInstanceOf(IllegalStateException.class).hasMessageContaining("JsonNode 칸 하나만");
    }


    @Test
    @DisplayName("목록의 최소 개수와 중복 금지가 스키마와 검사에 함께 걸리고, 숨긴 옛 칸은 스키마에 없지만 받는다")
    void limitsListAndAcceptsHiddenField() {
        assertThat(JSON.readTree(JSON.writeValueAsString(ToolArguments.schemaOf(ListArguments.class, "sample_note")))).isEqualTo(JSON.readTree("""
            {"type": "object", "required": ["ids"],
             "properties": {"ids": {"type": "array", "items": {"type": "integer"}, "minItems": 1, "maxItems": 2, "uniqueItems": true}}}"""));

        assertThat(ToolArguments.read(ListArguments.class, JSON.readTree("{\"ids\": [1, 2], \"old\": true}"))).isEqualTo(new ListArguments(List.of(1L, 2L), true));
        for (String rejected : List.of("{\"ids\": []}", "{\"ids\": [1, 1]}", "{\"ids\": [1, 2, 3]}", "{\"ids\": [1], \"old\": 3}")) {
            assertThatThrownBy(() -> ToolArguments.read(ListArguments.class, JSON.readTree(rejected))).as(rejected).isInstanceOf(McpArgumentsRejected.class);
        }
    }


    @Test
    @DisplayName("글의 목록에 준 길이 한도는 항목마다 스키마와 검사에 걸리고, 빈 항목과 글이 아닌 항목은 인자 오류다")
    void limitsEachTextItem() {
        assertThat(JSON.readTree(JSON.writeValueAsString(ToolArguments.schemaOf(TextListArguments.class, "sample_note")))).isEqualTo(JSON.readTree("""
            {"type": "object", "required": ["refs"],
             "properties": {"refs": {"type": "array", "items": {"type": "string", "minLength": 1, "maxLength": 3}}}}"""));

        assertThat(ToolArguments.read(TextListArguments.class, JSON.readTree("{\"refs\": [\"가나다\", \" 라 \"]}"))).isEqualTo(new TextListArguments(List.of("가나다", "라")));
        for (String rejected : List.of("{\"refs\": [\"가나다라\"]}", "{\"refs\": [\" \"]}", "{\"refs\": [3]}", "{\"refs\": [null]}")) {
            assertThatThrownBy(() -> ToolArguments.read(TextListArguments.class, JSON.readTree(rejected))).as(rejected).isInstanceOf(McpArgumentsRejected.class);
        }
    }


    @Test
    @DisplayName("기본값이 있는 칸은 필수가 아니라 required 에 없고 스키마에 default 로 나오며, 주지 않으면 그 값을 쓰고 null 은 거절한다")
    void fillsDefault() {
        assertThat(JSON.readTree(JSON.writeValueAsString(ToolArguments.schemaOf(DefaultArguments.class, "sample_note")))).isEqualTo(JSON.readTree("""
            {"type": "object",
             "properties": {"limit": {"type": "integer", "minimum": 1, "maximum": 50, "default": 10}}}"""));

        assertThat(ToolArguments.read(DefaultArguments.class, JSON.readTree("{}"))).isEqualTo(new DefaultArguments(10));
        assertThat(ToolArguments.read(DefaultArguments.class, JSON.readTree("{\"limit\": 3}"))).isEqualTo(new DefaultArguments(3));
        assertThatThrownBy(() -> ToolArguments.read(DefaultArguments.class, JSON.readTree("{\"limit\": null}")))
            .isInstanceOfSatisfying(McpArgumentsRejected.class, rejected -> assertThat(rejected.guide().text())
                .contains("limit 칸은 null을 받지 않습니다. 이 칸을 빼 주세요."));
        assertThatThrownBy(() -> ToolArguments.read(DefaultArguments.class, JSON.readTree("{\"limit\": 51}"))).isInstanceOf(McpArgumentsRejected.class);
    }


    @ParameterizedTest(name = "{0} 칸의 생략, null, 정상값을 각각 읽는다")
    @DisplayName("필수, 선택, 기본값이 있는 칸마다 생략과 null을 구별해 값이나 수정 안내를 준다")
    @CsvSource(value = {
        "required | | 빠진 칸입니다. required | required 칸은 필수입니다. 값을 채워 주세요.",
        "nullable | | |",
        "optional | | | optional 칸은 null을 받지 않습니다. 이 칸을 빼 주세요.",
        "limit | 10 | | limit 칸은 null을 받지 않습니다. 이 칸을 빼 주세요."
    }, delimiter = '|')
    void classifiesOmittedNullAndPresentFields(String field, @Nullable Integer omittedValue, @Nullable String omissionGuide, @Nullable String nullGuide) {
        ObjectNode omitted = JSON.createObjectNode().put("required", 1);
        omitted.remove(field);

        assertField(omitted, field, omittedValue, omissionGuide);
        assertField(omitted.deepCopy().putNull(field), field, null, nullGuide);
        assertField(omitted.deepCopy().put(field, 3), field, 3, null);
    }


    private static void assertField(ObjectNode given, String field, @Nullable Integer expected, @Nullable String guide) {
        if (guide != null) {
            assertThatThrownBy(() -> ToolArguments.read(AbsenceArguments.class, given))
                .isInstanceOfSatisfying(McpArgumentsRejected.class, rejected -> assertThat(rejected.guide().text()).contains(guide));
            return;
        }
        JsonNode actual = JSON.valueToTree(ToolArguments.read(AbsenceArguments.class, given));
        assertThat(actual.path(field)).isEqualTo(JSON.valueToTree(expected));
    }


    @Test
    @DisplayName("값 목록을 받은 그대로 넘기는 표시 없이 쓰면 시작하지 않는다")
    void refusesValuesWithoutAsGiven() {
        record Arguments(@ToolField(values = "on") String state) {
        }

        assertThatThrownBy(() -> ToolArguments.schemaOf(Arguments.class, "sample_note")).isInstanceOf(IllegalStateException.class).hasMessageContaining("asGiven");
    }


    @Test
    @DisplayName("이름이 겹치면 시작하지 않는다")
    void refusesDuplicateName() {
        assertThatThrownBy(() -> TestToolCatalogs.registryOf(new SampleOrderTool(), new SampleOrderTool()))
            .isInstanceOf(IllegalStateException.class).hasMessageContaining("도구 이름이 겹친다: account_save");
    }


    @Test
    @DisplayName("인터페이스로 만든 도구와 표시를 붙인 도구가 한 목록에 순서대로 나오고, 이름이 겹치면 시작하지 않는다")
    void joinsBothWays() {
        McpToolRegistry registry = TestToolCatalogs.registryOf(new SampleOrderTool(), new Implemented(McpToolName.ACCOUNT_LIST));

        assertThat(registry.definitions()).extracting(McpToolDefinition::name).containsExactly(McpToolName.ACCOUNT_LIST, McpToolName.ACCOUNT_SAVE);
        assertThat(registry.call(McpToolName.ACCOUNT_LIST, null, JSON.createObjectNode()).text()).isEqualTo("불렀다");
        assertThatThrownBy(() -> TestToolCatalogs.registryOf(new SampleOrderTool(), new Implemented(McpToolName.ACCOUNT_SAVE)))
            .isInstanceOf(IllegalStateException.class).hasMessageContaining("도구 이름이 겹친다: account_save");
    }


    @Test
    @DisplayName("인자를 받지 않는 도구는 빈 필수 목록을 알리고, 칸이 든 인자를 보내면 인자 오류다")
    void refusesArgumentsForNoArgumentTool() {
        McpToolRegistry registry = TestToolCatalogs.registryOf(new Implemented(McpToolName.ACCOUNT_LIST));

        assertThat(JSON.readTree(JSON.writeValueAsString(registry.definitions().getFirst().inputSchema()))).isEqualTo(JSON.readTree("""
            {"type": "object", "properties": {}, "required": []}"""));
        assertThatThrownBy(() -> registry.call(McpToolName.ACCOUNT_LIST, null, JSON.readTree("{\"memo\": \"x\"}"))).isInstanceOf(McpArgumentsRejected.class);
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
    @DisplayName("설명을 DB 로 옮긴 도구는 판이 바뀌면 새 글과 요지를 내고, 판이 그대로면 다시 만들지 않는다")
    void followsStoredText() {
        InstructionSets sets = mock(InstructionSets.class);
        InstructionSet first = stored("Search old talks.", "첫 줄.\n\n둘째 줄.\\n셋째 줄.");
        InstructionSet second = stored("Find old talks.", "고친 줄.");
        when(sets.current()).thenReturn(first, first, second);
        var registry = new McpToolRegistry(List.of(new McpConversationSearchTool(null, new PastConversationCalls(null))), new StaticListableBeanFactory(), sets);

        McpToolDefinition definition = registry.definitions().getFirst();

        assertThat(definition.description()).as("빈 줄은 빈칸 하나로, 글자 \\n 은 줄바꿈으로").isEqualTo("Search old talks. 첫 줄. 둘째 줄.\n셋째 줄.");
        assertThat(registry.definitions().getFirst()).isSameAs(definition);
        assertThat(TestToolCatalogs.definition(registry, McpToolName.CONVERSATION_SEARCH).description()).isEqualTo("Find old talks. 고친 줄.");
    }


    @Test
    @DisplayName("함께 쓰는 지시문을 고치면 그 글을 싣는 도구의 설명이 바뀌고, 두 글의 자리를 모두 채운다")
    void followsSharedText() {
        InstructionDeclaration update = ToolInstructions.of(McpToolName.TASK_UPDATE).orElseThrow();
        InstructionSet first = mock(InstructionSet.class);
        InstructionSet second = mock(InstructionSet.class);
        for (InstructionSet set : List.of(first, second)) {
            when(set.lead(update)).thenReturn("Update a task.");
            when(set.body(update)).thenReturn("앞 글.\n{{write-rules}}\n뒤 글.");
        }
        when(first.body(InstructionCatalog.TASK_WRITE_RULES)).thenReturn("첫 줄.\n{{start-text-max}}자까지.");
        when(second.body(InstructionCatalog.TASK_WRITE_RULES)).thenReturn("고친 {{start-text-max}}자.");
        InstructionSets sets = mock(InstructionSets.class);
        when(sets.current()).thenReturn(first, second);
        var registry = new McpToolRegistry(List.of(new McpTaskUpdateTool(null, null, null, null)), new StaticListableBeanFactory(), sets);

        assertThat(registry.definitions().getFirst().description()).isEqualTo("Update a task. 앞 글. 첫 줄. " + TaskToolInput.START_TEXT_MAX + "자까지. 뒤 글.");
        assertThat(registry.definitions().getFirst().description()).isEqualTo("Update a task. 앞 글. 고친 " + TaskToolInput.START_TEXT_MAX + "자. 뒤 글.");
    }


    @Test
    @DisplayName("DB 로 옮긴 설명의 자리와 도구가 주는 값이 다르면 시작하지 않는다")
    void refusesMismatchedSlots() {
        McpTaskUpdateTool tool = mock(McpTaskUpdateTool.class, CALLS_REAL_METHODS);
        for (ToolVariant wrong : List.of(ToolVariant.FIXED, ToolVariant.builder().fills(ToolVariant.fill("unknown", 1)).build())) {
            doReturn(wrong).when(tool).variant();
            assertThatThrownBy(() -> TestToolCatalogs.registryOf(tool))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("자리와 넣을 값이 다르다");
        }
    }


    @Test
    @DisplayName("DB 로 옮긴 설명에서 고른 문장이 선언과 다르면 시작하지 않는다")
    void refusesUnknownParts() {
        McpAgentStopTool tool = mock(McpAgentStopTool.class, CALLS_REAL_METHODS);
        for (ToolVariant wrong : List.of(ToolVariant.FIXED, ToolVariant.builder().parts(List.of("rules", "unknown")).build(),
            ToolVariant.builder().parts(List.of("rules")).leadPart("unknown").build())) {
            doReturn(wrong).when(tool).variant();
            assertThatThrownBy(() -> TestToolCatalogs.registryOf(tool))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("고른 문장이 선언과 다르다");
        }
    }


    @Test
    @DisplayName("영어 요지로 고른 문장도 자리를 채우고 한 줄로 잇는다")
    void fillsLeadPart() {
        InstructionDeclaration steps = ToolInstructions.of(McpToolName.AGENT_DELEGATE_STEPS).orElseThrow();
        InstructionSet set = mock(InstructionSet.class);
        when(set.body(InstructionCatalog.DELEGATION_TIER_RULES)).thenReturn("기준.");
        when(set.part(eq(steps), eq("rules"), anyMap())).thenReturn("글.");
        when(set.part(eq(steps), eq("plan.lead"), argThat((Map<String, String> values) -> values != null && values.containsKey("waitSeconds"))))
            .thenReturn("Plan\nlead.");
        InstructionSets sets = mock(InstructionSets.class);
        when(sets.current()).thenReturn(set);
        McpAgentDelegateStepsTool tool = mock(McpAgentDelegateStepsTool.class, CALLS_REAL_METHODS);
        doReturn(ToolVariant.builder().fills(ToolVariant.fill("waitSeconds", 0)).shared(List.of(DelegationCalls.TIER)).parts(List.of("rules"))
            .leadPart("plan.lead").build()).when(tool).variant();
        var registry = new McpToolRegistry(List.of(tool), new StaticListableBeanFactory(), sets);

        assertThat(registry.definitions().getFirst().description()).isEqualTo("Plan lead. 글.");
    }


    private static InstructionSet stored(String lead, String body) {
        InstructionDeclaration declaration = ToolInstructions.of(McpToolName.CONVERSATION_SEARCH).orElseThrow();
        InstructionSet set = mock(InstructionSet.class);
        when(set.lead(declaration)).thenReturn(lead);
        when(set.body(declaration)).thenReturn(body);
        return set;
    }


    @Test
    @DisplayName("설정에 따라 정의가 달라지는 도구는 목록을 낼 때마다 지금 설정의 요지와 지시문, 스키마를 내고 자리를 채운다")
    void followsVariant() {
        var tool = new Variable();
        McpToolRegistry registry = TestToolCatalogs.registryOf(tool);
        assertThat(registry.definitions().getFirst().description()).isEqualTo("Sample. 한 번에 3건까지 받는다.");

        tool.variant = ToolVariant.builder().lead("Other sample.").instructions(List.of("sample_order", "sample_placeholder")).schema("sample_note")
            .fills(ToolVariant.fill("sampleMax", 5)).build();

        McpToolDefinition definition = registry.definitions().getFirst();
        assertThat(definition.description()).isEqualTo("Other sample. 견본 주문을 받는다. 번호는 다시 쓰지 않는다. 한 번에 5건까지 받는다.");
        assertThat(JSON.readTree(JSON.writeValueAsString(definition.inputSchema())).at("/required/0").stringValue()).isEqualTo("text");
        assertThat(registry.definitions().getFirst()).as("같은 설정이면 다시 만들지 않는다").isSameAs(definition);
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

    @ToolOneOf(groups = {@ToolOneOf.Group("fresh"), @ToolOneOf.Group({"old", "revision"})})
    private record GroupArguments(@Nullable String fresh, @Nullable String old, @Nullable Long revision) {
    }

    private record StrictArguments(@ToolField(pattern = "^[1-9]+$") String asset, UUID id,
        @ToolField(min = 1, max = 30, nulls = ToolField.Nulls.SHOWN) @Nullable Integer limit,
        @ToolField(nulls = ToolField.Nulls.REJECTED) @Nullable Long page, @ToolField(schema = "sample_note") JsonNode note) {
    }

    private record DefaultArguments(@ToolField(min = 1, max = 50, defaults = "10") int limit) {
    }

    private record AbsenceArguments(int required, @Nullable Integer nullable,
        @ToolField(nulls = ToolField.Nulls.REJECTED) @Nullable Integer optional, @ToolField(defaults = "10") int limit) {
    }

    private record TextListArguments(@ToolField(minLength = 1, maxLength = 3) List<String> refs) {
    }

    private record ListArguments(@ToolField(minItems = 1, maxItems = 2, uniqueItems = true) List<Long> ids, @ToolField(hidden = true) @Nullable Boolean old) {
    }

    @ToolBody
    private record BodyArguments(JsonNode body) {
    }

    @ToolBody
    private record WrongBody(JsonNode body, String more) {
    }

    /** 하나만 받는 칸이 필수다. */
    @ToolOneOf("site")
    private record WrongChoice(String site) {
    }

    /** 도구 클래스와 인자 record, 지시문 파일만으로 더한 견본 도구다. 테스트 클래스 밖에 두면 app 테스트의 bean 검색에 잡혀 실제 도구 목록에 섞인다. */
    @McpToolBean
    public static class SampleOrderTool implements VariableTools {

        @Override
        public ToolVariant variantOf(McpToolName tool) {
            return ToolVariant.builder().instructions(List.of("sample_order")).build();
        }


        @McpToolMethod(name = McpToolName.ACCOUNT_SAVE, order = 20, lead = "Take a sample order.", rules = McpToolRule.RETRYABLE)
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

    /** 인터페이스로 만든, 인자를 받지 않는 견본 도구다. */
    private record Implemented(McpToolName name) implements McpTool<NoArguments> {
        @Override
        public int order() {
            return 10;
        }


        @Override
        public String lead() {
            return "Sample.";
        }


        @Override
        public Class<NoArguments> arguments() {
            return NoArguments.class;
        }


        @Override
        public ToolVariant variant() {
            return ToolVariant.builder().instructions(List.of("sample_order")).build();
        }


        @Override
        public McpToolResult call(McpCaller caller, NoArguments arguments) {
            return McpToolResult.text("불렀다");
        }
    }

    @McpToolBean
    public static class NoInstructions implements VariableTools {
        @Override
        public ToolVariant variantOf(McpToolName tool) {
            return ToolVariant.builder().instructions(List.of("sample_missing")).build();
        }


        @McpToolMethod(name = McpToolName.ACCOUNT_LIST, order = 1, lead = "Sample.")
        public McpToolResult call(McpCaller caller) {
            return null;
        }
    }

    @McpToolBean
    public static class Placeholder implements VariableTools {
        @Override
        public ToolVariant variantOf(McpToolName tool) {
            return ToolVariant.builder().instructions(List.of("sample_placeholder")).build();
        }


        @McpToolMethod(name = McpToolName.ACCOUNT_SAVE, order = 1, lead = "Sample.")
        public McpToolResult call(McpCaller caller) {
            return null;
        }
    }

    @McpToolBean
    public static class Variable implements VariableTools {
        private ToolVariant variant = ToolVariant.builder().instructions(List.of("sample_placeholder")).fills(ToolVariant.fill("sampleMax", 3)).build();


        @McpToolMethod(name = McpToolName.ACCOUNT_SAVE, order = 1, lead = "Sample.")
        public McpToolResult call(McpCaller caller) {
            return null;
        }


        @Override
        public ToolVariant variantOf(McpToolName tool) {
            return variant;
        }
    }

    @McpToolBean
    public static class MapResult {
        @McpToolMethod(name = McpToolName.ACCOUNT_SAVE, order = 1, lead = "Sample.")
        public Map<String, Object> call(McpCaller caller) {
            return Map.of();
        }
    }

    @McpToolBean
    public static class MapArguments {
        @McpToolMethod(name = McpToolName.ACCOUNT_SAVE, order = 1, lead = "Sample.")
        public McpToolResult call(McpCaller caller, Map<String, Object> arguments) {
            return null;
        }
    }

    @McpToolBean
    public static class NoCaller {
        @McpToolMethod(name = McpToolName.ACCOUNT_SAVE, order = 1, lead = "Sample.")
        public McpToolResult call(SampleOrderArguments arguments) {
            return null;
        }
    }

    @McpToolBean
    public static class MapField implements VariableTools {
        @Override
        public ToolVariant variantOf(McpToolName tool) {
            return ToolVariant.builder().instructions(List.of("sample_order")).build();
        }


        public record Arguments(Map<String, Object> values) {
        }


        @McpToolMethod(name = McpToolName.ACCOUNT_SAVE, order = 1, lead = "Sample.")
        public McpToolResult call(McpCaller caller, Arguments arguments) {
            return null;
        }
    }
}
