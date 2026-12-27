package com.bifos.assistant.orchestration.trace.domain;

import com.bifos.assistant.shared.domain.type.McpToolName;
import com.bifos.assistant.usage.execution.domain.ExecutionEvent;
import java.util.List;
import java.util.Locale;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * 실패한 예약 작업 도구의 인자에서 지시문({@code instruction}), 사용자의 글을 옮긴 인용({@code request_quotes}), 시작 글({@code start_text})을 가린다. 암호화해
 * 저장하는 글이라 로그와 실행 기록에 원문을 두지 않는다. 이름과 시각 같은 다른 칸은 실패한 까닭을 보려고 남긴다(docs/features/agent/run-trace/design.md 의 「실패한 호출의 인자」).
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class TaskTextArguments {

    private static final List<McpToolName> TOOLS = List.of(McpToolName.TASK_CREATE, McpToolName.TASK_UPDATE);
    /** 밑줄과 하이픈, 대소문자를 뺀 칸 이름이다. 모델이 칸 이름을 틀리게 적어 실패한 호출도 가린다. */
    private static final List<String> FIELDS = List.of("instruction", "requestquote", "starttext");
    private static final String HIDDEN = "[가림]";
    private static final int NESTED_DEPTH_LIMIT = 4;
    private static final JsonMapper MAPPER = JsonMapper.builder().build();


    /** 예약 작업 도구나 그 도구를 부른 중계 도구가 아니거나 가릴 칸이 없으면 받은 글 그대로다. JSON 으로 읽지 못하면 통째로 가린다. */
    public static String mask(String argsJson, String toolName) {
        if (argsJson == null || !taskTool(argsJson, toolName) || !namesField(argsJson)) {
            return argsJson;
        }
        try {
            return MAPPER.writeValueAsString(mask(MAPPER.readTree(argsJson), 0));
        } catch (JacksonException ex) {
            // 파싱 예외에는 원문 조각이 실릴 수 있어 기록하지 않는다
            return HIDDEN;
        }
    }


    private static boolean taskTool(String argsJson, String toolName) {
        if (ExecutionEvent.BRIDGE_TOOL.equals(toolName)) {
            return TOOLS.stream().anyMatch(tool -> argsJson.contains(tool.wire()));
        }
        return TOOLS.stream().anyMatch(tool -> tool.recordedAs(toolName));
    }


    private static JsonNode mask(JsonNode node, int depth) {
        if (node.isObject()) {
            ObjectNode result = MAPPER.createObjectNode();
            node.properties().forEach(entry -> result.set(entry.getKey(), namesField(entry.getKey())
                ? MAPPER.getNodeFactory().stringNode(HIDDEN)
                : mask(entry.getValue(), depth)));
            return result;
        }
        if (node.isArray()) {
            ArrayNode result = MAPPER.createArrayNode();
            node.forEach(value -> result.add(mask(value, depth)));
            return result;
        }
        return node.isString() && namesField(node.asString()) ? MAPPER.getNodeFactory().stringNode(text(node.asString(), depth)) : node;
    }


    /** 중계 도구의 안쪽 인자처럼 글 안에 든 JSON 도 같은 규칙으로 가린다. JSON 이 아니면 어디까지가 가릴 글인지 몰라 그 글을 통째로 가린다. */
    private static String text(String value, int depth) {
        if (depth >= NESTED_DEPTH_LIMIT) {
            return HIDDEN;
        }
        try {
            JsonNode nested = MAPPER.readTree(value);
            return nested.isContainer() || nested.isString() ? MAPPER.writeValueAsString(mask(nested, depth + 1)) : HIDDEN;
        } catch (JacksonException ex) {
            return HIDDEN;
        }
    }


    private static boolean namesField(String text) {
        String key = normalized(text);
        return FIELDS.stream().anyMatch(key::contains);
    }


    private static String normalized(String text) {
        return text.replaceAll("[_-]", "").toLowerCase(Locale.ROOT);
    }
}
