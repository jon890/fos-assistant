package com.bifos.assistant.mcp.tool.knowledge.application.service;

import com.bifos.assistant.shared.domain.type.McpToolName;
import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.mcp.tool.knowledge.application.dto.KnowledgeArchiveArguments;
import com.bifos.assistant.mcp.tool.knowledge.application.support.KnowledgeFailures;
import com.bifos.assistant.mcp.application.McpCaptureJudge;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.domain.McpToolRule;
import com.bifos.assistant.memory.application.KnowledgeDocuments;
import com.bifos.assistant.memory.application.MemoryService;
import com.bifos.assistant.memory.application.dto.KnowledgeArchiveRequest;
import com.bifos.assistant.memory.application.dto.KnowledgeResult;
import com.bifos.assistant.shared.util.ToolFailureText;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import com.bifos.assistant.mcp.registry.application.port.McpTool;
import java.util.Set;
import org.springframework.stereotype.Component;

/** 개인 지식 문서나 기억 하나를 보관하는 도구다. 주인은 origin 실행의 사용자다(docs/features/proactive/personal-knowledge/README.md 의 「정한 규칙」). */
@Component
@Slf4j
@RequiredArgsConstructor
public class McpKnowledgeArchiveTool implements McpTool<KnowledgeArchiveArguments> {
    private final KnowledgeDocuments knowledge;
    private final MemoryService memories;
    private final McpCaptureJudge judge;


    @Override
    public McpToolName name() {
        return McpToolName.KNOWLEDGE_ARCHIVE;
    }


    @Override
    public int order() {
        return 590;
    }


    @Override
    public String lead() {
        return "Archive a knowledge document or memory so it can be restored later.";
    }


    @Override
    public Set<McpToolRule> rules() {
        return Set.of(McpToolRule.WRITES_MEMORY, McpToolRule.MEMORY_JOB);
    }


    @Override
    public Class<KnowledgeArchiveArguments> arguments() {
        return KnowledgeArchiveArguments.class;
    }


    @Override
    public McpToolResult call(McpCaller caller, KnowledgeArchiveArguments arguments) {
        AgentExecution origin = caller.originExecution();
        KnowledgeResult result = knowledge.archive(caller.user(), caller.memoryAccess(memories::accessOf), new KnowledgeArchiveRequest(
            arguments.memoryId(), origin.id(), origin.conversationId(), origin.conversationId() != null && judge.externalRead(origin.conversationId())),
            judge.organizeScopeOf(caller));
        log.info("knowledge archive userId={} executionId={} outcome={}", caller.user().id(), origin.id(), result.outcome());
        return archiveResult(result);
    }


    /** 보관 결과마다의 글과 {@code isError} 다. 저장 도구가 아니므로 저장 여부 줄이 없다. */
    private static McpToolResult archiveResult(KnowledgeResult result) {
        return switch (result.outcome()) {
            case ARCHIVED -> McpToolResult.text("보관했다. 이제 어느 실행에도 들어가지 않는다. 사용자 화면에 「보관했어요」 와 되돌리기가 보인다. 답에서 보관했다고 알린다.");
            case ALREADY_ARCHIVED -> McpToolResult.text("이미 보관한 것이다.");
            case RESTORED_KEPT -> McpToolResult.text("사람이 되살린 문서라 보관하지 않았다. 그대로 둔다.");
            case TARGET_NOT_FOUND -> McpToolResult.failed(ToolFailureText.alternative(
                "보관할 지식 문서나 기억을 찾지 못했다.", "memory_search 로 번호를 찾아 다시 부른다"));
            case ENCRYPTION_UNAVAILABLE -> McpToolResult.failed(KnowledgeFailures.ENCRYPTION_UNAVAILABLE);
            case DAILY_LIMIT -> McpToolResult.failed(KnowledgeFailures.DAILY_LIMIT);
            default -> throw new IllegalStateException("not an archive outcome: " + result.outcome());
        };
    }
}
