package com.bifos.assistant.mcp.tool.memory.application;

import com.bifos.assistant.shared.domain.type.McpToolName;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.domain.McpToolRule;
import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.mcp.tool.memory.application.dto.MemoryReadArguments;
import com.bifos.assistant.mcp.tool.memory.domain.MemoryFingerprint;
import com.bifos.assistant.mcp.tool.memory.domain.MemoryKindArguments;
import com.bifos.assistant.memory.application.KnowledgeDocuments;
import com.bifos.assistant.memory.application.MemoryService;
import com.bifos.assistant.memory.application.dto.MemoryAccess;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.usage.execution.application.dto.ContextSourceRef;
import com.bifos.assistant.usage.execution.application.ExecutionContextSourceWriter;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.shared.util.ToolFailureText;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import com.bifos.assistant.mcp.registry.application.port.McpTool;
import java.util.Set;
import org.springframework.stereotype.Component;

/** 저장된 기억이나 문서 하나의 본문을 읽는 도구다. 사용자와 볼 수 있는 영역은 origin 실행이 정한다. */
@Component
@Slf4j
@RequiredArgsConstructor
public class McpMemoryReadTool implements McpTool<MemoryReadArguments> {
    private final MemoryService memories;
    private final KnowledgeDocuments knowledge;
    /** 본문을 낸 항목을 그 실행의 문맥 기록 끝에 덧붙인다. */
    private final ExecutionContextSourceWriter contextSourceWriter;


    @Override
    public McpToolName name() {
        return McpToolName.MEMORY_READ;
    }


    @Override
    public int order() {
        return 10;
    }


    @Override
    public Set<McpToolRule> rules() {
        return Set.of(McpToolRule.RETRYABLE, McpToolRule.MEMORY_JOB);
    }


    @Override
    public Class<MemoryReadArguments> arguments() {
        return MemoryReadArguments.class;
    }


    @Override
    public McpToolResult call(McpCaller caller, MemoryReadArguments arguments) {
        CurrentUser user = caller.user();
        long id = arguments.id();
        try {
            MemoryAccess access = caller.memoryAccess(memories::accessOf);
            Memory memory = memories.bodyFor(user, access, id);
            // 지식 문서면 본문의 [[key]] 를 번호로 푼 줄을 덧붙인다. 지문은 본문만 해시하고 덧붙인 줄 뒤에 둔다
            String body = memories.contentOf(memory);
            String content = body + knowledge.appendixOf(user, access, memory)
                + (caller.organizing() ? knowledge.selfLinkOf(memory) : "") + MemoryKindArguments.lineOf(memory.kinds())
                + (arguments.fingerprint() ? MemoryFingerprint.lineOf(body) : "");
            log.info("memory read userId={} memoryId={} executionId={}", user.id(), id, caller.executionId());
            // 본문을 낸 호출만 도구 호출 id 와 함께 남긴다. 작업 과정의 「기억을 떠올렸어요」 줄이 이 줄로 제목을 붙인다
            ContextSourceRef read = new ContextSourceRef("MEMORY_READ", "memory:" + id, "INLINE", "UNKNOWN");
            contextSourceWriter.append(caller.executionId(), read, caller.context().toolCallId());
            return new McpToolResult(content, false);
        } catch (ApiException ex) {
            if (ex.code() == ErrorCode.MEMORY_NOT_FOUND) {
                return McpToolResult.failed(ToolFailureText.alternative("Memory 항목을 읽을 수 없습니다.", "memory_search 로 다른 항목을 찾는다"));
            }
            throw ex;
        }
    }
}
