package com.bifos.assistant.mcp.tool.knowledge.application;

import com.bifos.assistant.shared.domain.type.McpToolName;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.memory.application.KnowledgeDocuments;
import com.bifos.assistant.memory.domain.MemoryTopics;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/** 기억을 읽기만 하는 답에서도 여는 쓰기인지 도구를 부르기 전에 본다. 예매와 딸린 기록의 묶음만 연다. */
@Component
@RequiredArgsConstructor
public class LinkedRecordWrites {
    private final KnowledgeDocuments knowledge;


    /**
     * 묶음 하나만 새로 쓰거나 고치는 {@code knowledge_write} 호출인가. 옛 문서를 대신하는 쓰기는 아니다. 인자 모양이 틀리면 거짓이다.
     *
     * @param arguments 아직 검사하지 않은 인자
     */
    public boolean only(McpCaller caller, McpToolName tool, JsonNode arguments) {
        JsonNode key = arguments.get("document_key");
        JsonNode memoryId = arguments.get("memory_id");
        if (tool != McpToolName.KNOWLEDGE_WRITE || arguments.has("replaces") || (key == null) == (memoryId == null)) {
            return false;
        }
        // 새 문서면 key 의 앞머리로, 고치기면 요청자의 묶음 번호인지로 본다
        return key != null
            ? key.isString() && MemoryTopics.linkedRecord(key.stringValue())
            : memoryId.isIntegralNumber() && memoryId.canConvertToLong() && knowledge.ownsLinkedRecord(caller.user(), memoryId.longValue());
    }
}
