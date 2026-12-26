package com.bifos.assistant.mcp.tool.memory.application;

import com.bifos.assistant.shared.domain.type.McpToolName;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.domain.McpToolRule;
import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.mcp.registry.domain.McpArgumentsRejected;
import com.bifos.assistant.mcp.registry.domain.McpToolMethod;
import com.bifos.assistant.mcp.registry.domain.McpToolBean;
import com.bifos.assistant.mcp.tool.memory.application.dto.MemoryKindMatches;
import com.bifos.assistant.mcp.tool.memory.application.dto.MemoryReadArguments;
import com.bifos.assistant.mcp.tool.memory.application.dto.MemorySearchArguments;
import com.bifos.assistant.mcp.tool.memory.application.dto.MemoryTextMatches;
import com.bifos.assistant.mcp.tool.memory.domain.MemoryKindArguments;
import com.bifos.assistant.memory.application.KnowledgeDocuments;
import com.bifos.assistant.memory.application.MemoryService;
import com.bifos.assistant.memory.application.dto.MemoryAccess;
import com.bifos.assistant.memory.application.dto.MemoryKindsCursor;
import com.bifos.assistant.memory.application.dto.MemoryKindsPage;
import com.bifos.assistant.memory.application.dto.MemorySearchCursor;
import com.bifos.assistant.memory.application.dto.MemorySearchPage;
import com.bifos.assistant.memory.domain.MemoryKinds;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.usage.execution.application.dto.ContextSourceRef;
import com.bifos.assistant.usage.execution.application.ExecutionContextSourceWriter;
import com.bifos.assistant.memory.application.QueryEmbedder;
import com.bifos.assistant.shared.config.ServiceTimeProperties;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.shared.util.ToolFailureText;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;

/** 저장된 기억과 문서를 찾고 읽는 도구다. 사용자와 볼 수 있는 영역은 origin 실행이 정한다. */
@McpToolBean
@Slf4j
@RequiredArgsConstructor
public class McpMemoryReadTool {

    private static final ToolFailureText SEARCH_RESTART = ToolFailureText.alternative(
        "검색 순위가 앞 페이지와 달라졌습니다.", "cursor 없이 다시 검색한다");
    private static final String SEARCH_RESTART_REASON = "search_restart";

    private final MemoryService memories;
    private final KnowledgeDocuments knowledge;
    private final QueryEmbedder queryEmbedder;
    /** 본문을 낸 항목을 그 실행의 문맥 기록 끝에 덧붙인다. */
    private final ExecutionContextSourceWriter contextSourceWriter;
    private final ServiceTimeProperties serviceTime;


    @McpToolMethod(name = McpToolName.MEMORY_READ, order = 10, lead = "Read the full body of a saved memory item by its id.",
        rules = {McpToolRule.RETRYABLE, McpToolRule.MEMORY_JOB})
    public McpToolResult read(McpCaller caller, MemoryReadArguments arguments) {
        CurrentUser user = caller.user();
        long id = arguments.id();
        try {
            MemoryAccess access = caller.memoryAccess(memories::accessOf);
            Memory memory = memories.bodyFor(user, access, id);
            // 지식 문서면 본문의 [[key]] 를 번호로 푼 줄을 덧붙인다
            String content = memories.contentOf(memory) + knowledge.appendixOf(user, access, memory)
                + (caller.organizing() ? knowledge.selfLinkOf(memory) : "") + MemoryKindArguments.lineOf(memory.kinds());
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


    /** 제목만 반환한다. 본문 사용 기록은 뒤이은 성공한 {@code memory_read} 가 남긴다. */
    @McpToolMethod(name = McpToolName.MEMORY_SEARCH, order = 290, lead = "Search saved memories and documents by text, or list career documents by kind.",
        rules = {McpToolRule.RETRYABLE, McpToolRule.MEMORY_JOB})
    public McpToolResult search(McpCaller caller, MemorySearchArguments arguments) {
        return arguments.kinds() == null ? byText(caller, arguments) : byKinds(caller, arguments);
    }


    private McpToolResult byText(McpCaller caller, MemorySearchArguments arguments) {
        String query = arguments.query();
        MemorySearchCursor cursor = arguments.cursor() == null ? MemorySearchCursor.first(query)
            : MemorySearchCursor.parse(arguments.cursor()).filter(parsed -> parsed.matches(query)).orElseThrow(McpArgumentsRejected::new);
        // 질문 임베딩은 검색의 2초 트랜잭션 밖에서 한다. 늦거나 실패하면 키워드 점수만 쓴다
        // 키워드만으로 매긴 검색의 다음 페이지는 같은 규칙으로 잇도록 임베딩하지 않는다
        Optional<float[]> queryVector = cursor.needsQueryVector() ? queryEmbedder.embed(query) : Optional.empty();
        MemorySearchPage page;
        try {
            page = memories.searchFor(caller.user(), caller.memoryAccess(memories::accessOf), query, arguments.limit(), cursor, queryVector);
        } catch (ApiException ex) {
            if (ex.code() == ErrorCode.VALIDATION_FAILED) {
                throw new McpArgumentsRejected(SEARCH_RESTART, SEARCH_RESTART_REASON);
            }
            throw ex;
        }
        log.info("memory search executionId={} resultCount={} selector={}", caller.executionId(), page.items().size(), page.selector());
        List<MemoryTextMatches.Item> items = page.items().stream()
            .map(item -> new MemoryTextMatches.Item(item.id(), item.title(), item.revision(), serviceTimeOf(item.updatedAt()), item.kinds())).toList();
        return McpToolResult.external(new MemoryTextMatches(items, page.nextCursor()));
    }


    /** 종류로 찾는다. 고르는 규칙과 받는 칸은 {@code docs/features/memory/career-doc-types/design.md} 의 「종류로 찾기」 가 갖는다. 종류는 로그에 남기지 않는다. */
    private McpToolResult byKinds(McpCaller caller, MemorySearchArguments arguments) {
        MemoryKinds kinds = new MemoryKinds(arguments.kinds());
        MemoryKindsCursor cursor = arguments.cursor() == null ? MemoryKindsCursor.first(kinds)
            : MemoryKindsCursor.parse(arguments.cursor(), kinds).orElseThrow(() -> new McpArgumentsRejected(SEARCH_RESTART, SEARCH_RESTART_REASON));
        MemoryKindsPage page = memories.findByKinds(caller.user(), caller.memoryAccess(memories::accessOf), kinds, arguments.limit(), cursor);
        log.info("memory kinds search executionId={} resultCount={}", caller.executionId(), page.items().size());
        List<MemoryKindMatches.Item> items = page.items().stream()
            .map(item -> new MemoryKindMatches.Item(item.id(), item.title(), item.kinds(), serviceTimeOf(item.updatedAt()))).toList();
        return McpToolResult.external(new MemoryKindMatches(items, page.nextCursor()));
    }


    private @Nullable String serviceTimeOf(@Nullable Instant at) {
        return at == null ? null : at.atZone(serviceTime.zone()).toOffsetDateTime().toString();
    }
}
