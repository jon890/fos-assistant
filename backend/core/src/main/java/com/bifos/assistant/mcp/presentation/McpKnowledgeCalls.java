package com.bifos.assistant.mcp.presentation;

import static com.bifos.assistant.mcp.presentation.McpRpc.INVALID_ARGUMENTS;
import static com.bifos.assistant.mcp.presentation.McpRpc.invalidParams;
import static com.bifos.assistant.mcp.presentation.McpRpc.response;

import com.bifos.assistant.mcp.tool.memory.domain.MemoryKindArguments;
import com.bifos.assistant.mcp.tool.knowledge.application.McpKnowledgeTools;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * 지식 문서 도구의 인자 모양을 확인하고 {@link McpKnowledgeTools} 로 넘긴다. 스키마를 벗어난 인자는 다른 도구처럼 JSON-RPC 인자 오류다. 모르는 칸(예:
 * {@code scope})도 인자 오류라 모델이 그룹 문서를 고르는 길이 없다. {@code collection} 은 글이면 받고, 그 실행이 받는 영역인지는 도구가 본다.
 */
@Component
@RequiredArgsConstructor
public class McpKnowledgeCalls {
    private static final Set<String> WRITE_FIELDS = Set.of("document_key", "title", "content", "summary", "memory_id", "propose_only", "replaces", "collection",
        MemoryKindArguments.FIELD);
    private static final Set<String> ARCHIVE_FIELDS = Set.of("memory_id", "propose_only");
    private final McpKnowledgeTools tools;


    /** 새 문서는 {@code document_key} 가, 고치기는 {@code memory_id} 가 있고 둘 다 있거나 둘 다 없으면 인자 오류다. */
    Map<String, Object> write(McpCaller caller, JsonNode id, JsonNode arguments) {
        JsonNode key = arguments.get("document_key");
        JsonNode memoryId = arguments.get("memory_id");
        if (!WRITE_FIELDS.containsAll(arguments.propertyNames())
            || !text(arguments, "title", McpKnowledgeTools.TITLE_MAX)
            || !text(arguments, "content", McpKnowledgeTools.CONTENT_MAX)
            || (key == null) == (memoryId == null)
            || (key != null && (!key.isString() || !McpKnowledgeTools.DOCUMENT_KEY.matcher(key.stringValue()).matches()))
            || (memoryId != null && !integer(memoryId))
            || !summary(arguments)
            || !optionalText(arguments, "collection")
            || !flag(arguments)
            || !MemoryKindArguments.valid(arguments, 1)
            || !McpDtos.MemoryRememberArguments.validReplaces(arguments, caller.organizing())) {
            return invalidParams(id, INVALID_ARGUMENTS);
        }
        JsonNode summary = arguments.get("summary");
        return response(id, tools.write(
            caller,
            key == null ? null : key.stringValue(),
            arguments.get("title").stringValue(),
            arguments.get("content").stringValue(),
            summary == null ? null : summary.stringValue(),
            memoryId == null ? null : memoryId.longValue(),
            McpDtos.MemoryRememberArguments.replaces(arguments.get("replaces")),
            arguments.has("collection") ? arguments.get("collection").stringValue() : null,
            MemoryKindArguments.kindsOf(arguments)));
    }


    /** 예매와 딸린 기록의 묶음 하나만 새로 쓰거나 고치는 호출인가. 옛 문서를 대신하는 쓰기는 아니다. 인자 모양이 틀리면 거짓이다. */
    boolean writesLinkedRecordOnly(McpCaller caller, JsonNode arguments) {
        JsonNode key = arguments.get("document_key");
        JsonNode memoryId = arguments.get("memory_id");
        if (arguments.has("replaces") || (key == null) == (memoryId == null)
            || key != null && !key.isString() || memoryId != null && !integer(memoryId)) {
            return false;
        }
        return tools.writesLinkedRecord(caller, key == null ? null : key.stringValue(), memoryId == null ? null : memoryId.longValue());
    }


    Map<String, Object> archive(McpCaller caller, JsonNode id, JsonNode arguments) {
        JsonNode memoryId = arguments.get("memory_id");
        if (!ARCHIVE_FIELDS.containsAll(arguments.propertyNames()) || memoryId == null || !integer(memoryId) || !flag(arguments)) {
            return invalidParams(id, INVALID_ARGUMENTS);
        }
        return response(id, tools.archive(caller, memoryId.longValue()));
    }


    private static boolean integer(JsonNode node) {
        return node.isIntegralNumber() && node.canConvertToLong();
    }


    /** 옛 인자 {@code propose_only} 는 받고 버린다. 옛 스킬과 옛 도구 정의를 기억하는 모델이 인자 오류를 받지 않게 한다(ADR-20261204 / memory-auto-save). */
    private static boolean flag(JsonNode arguments) {
        JsonNode node = arguments.get("propose_only");
        return node == null || node.isBoolean();
    }


    /** 요약은 없거나 글이다. 빈 글은 요약을 지운다. 길이는 도구가 본다. */
    private static boolean summary(JsonNode arguments) {
        return optionalText(arguments, "summary");
    }


    private static boolean optionalText(JsonNode arguments, String field) {
        JsonNode node = arguments.get(field);
        return node == null || node.isString();
    }


    /** 비지 않은 글이고 앞뒤 공백을 뗀 길이가 상한 안이다. */
    private static boolean text(JsonNode arguments, String name, int max) {
        JsonNode node = arguments.get(name);
        if (node == null || !node.isString()) {
            return false;
        }
        String value = node.stringValue().strip();
        return !value.isEmpty() && value.codePointCount(0, value.length()) <= max;
    }
}
