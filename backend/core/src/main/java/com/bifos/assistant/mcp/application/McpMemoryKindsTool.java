package com.bifos.assistant.mcp.application;

import static com.bifos.assistant.mcp.application.McpToolService.saveResult;

import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.application.dto.McpToolDeclaration;
import com.bifos.assistant.mcp.domain.McpToolRule;
import com.bifos.assistant.memory.application.MemoryCaptureService;
import com.bifos.assistant.memory.application.MemoryService;
import com.bifos.assistant.memory.application.dto.MemoryRememberResult;
import com.bifos.assistant.memory.domain.MemoryKinds;
import com.bifos.assistant.memory.domain.type.MemoryKind;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;

/**
 * 본문을 받지 않고 커리어 문서의 종류만 바꾸는 MCP 도구 {@code memory_set_kinds} 와, 저장과 찾기 도구가 함께 쓰는 {@code kinds} 인자의 정의와 검사다. 계약은
 * {@code docs/features/memory/career-doc-types/design.md} 의 「종류를 붙이는 도구」 가 갖는다.
 */
@Service
@RequiredArgsConstructor
public class McpMemoryKindsTool {
    public static final String NAME = "memory_set_kinds";
    /** 세 도구가 함께 쓰는 인자 이름이다. */
    public static final String FIELD = "kinds";

    /** 저장 도구 둘의 정의에 함께 싣는 규칙이다. */
    static final String KINDS_RULE = "커리어(경력, 역할 선호, 지원 이력, 이력서, 공부, 면접 준비) 글이면 kinds 에 맞는 종류를 모두 준다. 커리어가 아닌 글에는 주지 않는다. "
        + "고칠 때 주지 않으면 지금 종류를 두고, 주면 그 목록으로 바꾼다. 본문을 그대로 두고 종류만 바꾸거나 떼려면 memory_set_kinds 를 쓴다. "
        + "status=kinds_updated 면 종류를 바꿨다고 말하고 내용을 저장했다고 하지 않는다. ";

    private static final String KIND_LIST = Arrays.stream(MemoryKind.values())
        .map(kind -> kind.key() + "=" + kind.label() + "(" + kind.holds() + ")")
        .collect(Collectors.joining(", "));
    private static final String DESCRIPTION = "이미 저장된 기억이나 문서 하나의 커리어 종류를 kinds 목록으로 바꾼다. 본문과 요약은 그대로다. 사용자 승인 없이 바로 반영된다. "
        + "종류가 없는 커리어 문서를 읽었거나, 사용자가 「그건 지원 이력이 아니라 면접 준비야」 처럼 종류를 고쳐 주면 부른다. "
        + "kinds 에는 남길 종류를 모두 준다. 빈 배열이면 모두 뗀다. 커리어가 아닌 글에는 붙이지 않는다. 그룹 기억과 작업 지식에는 붙일 수 없다. "
        + "memory_id 는 지시문이나 memory_search 결과의 번호다. "
        + "첫 줄이 saved=true 면 종류를 바꿨다고 짧게 말하고 내용을 저장했다고 하지 않는다. saved=false 면 바꾸지 못한 것이고, saved=unknown 이거나 결과에 saved 가 없으면 확인되지 않은 것이다.";
    private static final Set<String> FIELDS = Set.of("memory_id", FIELD);

    private final MemoryCaptureService memoryCaptures;
    private final MemoryService memories;


    McpToolDeclaration declaration() {
        return new McpToolDeclaration(
            NAME, "Set the career document kinds of a saved memory without changing its text.",
            DESCRIPTION,
            Map.of(
                "type", "object", "additionalProperties", false,
                "properties", Map.of("memory_id", Map.of("type", "integer"), FIELD, schema(0)),
                "required", List.of("memory_id", FIELD)),
            McpToolRule.WRITES_MEMORY, McpToolRule.REPORTS_SAVE);
    }


    /**
     * {@code kinds} 인자의 정의다.
     *
     * @param min 가장 적게 줄 수 있는 수. 종류를 떼는 길은 {@code memory_set_kinds} 뿐이라 다른 도구는 1 이다
     */
    static Map<String, Object> schema(int min) {
        return Map.of(
            "type", "array",
            "items", Map.of("type", "string", "enum", Arrays.stream(MemoryKind.values()).map(MemoryKind::key).toList()),
            "minItems", min,
            "maxItems", MemoryKind.values().length,
            "uniqueItems", true,
            "description", "커리어 문서의 종류. " + KIND_LIST);
    }


    /** 새 도구의 인자 모양이 맞는가. */
    public static boolean accepts(JsonNode arguments) {
        JsonNode memoryId = arguments.get("memory_id");
        return FIELDS.containsAll(arguments.propertyNames())
            && memoryId != null && memoryId.isIntegralNumber() && memoryId.canConvertToLong()
            && given(arguments) && valid(arguments, 0);
    }


    /** {@code kinds} 를 줬는가. {@code null} 은 주지 않은 것이다. */
    public static boolean given(JsonNode arguments) {
        return arguments.hasNonNull(FIELD);
    }


    /** 주지 않았거나, 여섯 가운데의 key 를 {@code min} 개부터 겹치지 않게 적은 배열인가. 하나라도 틀리면 거짓이라 나머지만 저장하지 않는다. */
    public static boolean valid(JsonNode arguments, int min) {
        if (!given(arguments)) {
            return true;
        }
        JsonNode value = arguments.get(FIELD);
        if (!value.isArray() || value.size() < min) {
            return false;
        }
        Set<String> seen = new HashSet<>();
        for (JsonNode node : value) {
            if (!node.isString() || MemoryKind.ofKey(node.stringValue()).isEmpty() || !seen.add(node.stringValue())) {
                return false;
            }
        }
        return true;
    }


    /** 모양 검사를 마친 인자의 종류다. 주지 않았으면 null 이다. */
    public static MemoryKinds kindsOf(JsonNode arguments) {
        if (!given(arguments)) {
            return null;
        }
        List<String> keys = new ArrayList<>();
        arguments.get(FIELD).forEach(node -> keys.add(node.stringValue()));
        return MemoryKinds.ofKnownKeys(keys);
    }


    /** 모양 검사를 마친 인자로 종류를 바꾼다. */
    public Map<String, Object> set(McpCaller caller, JsonNode arguments) {
        MemoryRememberResult result = memoryCaptures.setKinds(
            caller.user(), caller.memoryAccess(memories::accessOf), arguments.get("memory_id").longValue(), kindsOf(arguments));
        return saveResult(McpMemoryRemember.statusOf(result.outcome()), result.memoryId(), result.kinds().keys(), List.of(),
            McpMemoryRemember.resultOf(result, false));
    }
}
