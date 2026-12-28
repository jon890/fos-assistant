package com.bifos.assistant.mcp.tool.memory.application.service;

import com.bifos.assistant.shared.domain.type.McpToolName;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.domain.McpToolRule;
import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.mcp.registry.domain.McpArgumentsRejected;
import com.bifos.assistant.mcp.tool.memory.application.dto.MemoryKindMatches;
import com.bifos.assistant.mcp.tool.memory.application.dto.MemorySearchArguments;
import com.bifos.assistant.mcp.tool.memory.application.dto.MemoryTextMatches;
import com.bifos.assistant.memory.application.MemoryMerges;
import com.bifos.assistant.memory.application.MemoryService;
import com.bifos.assistant.memory.application.dto.MemoryAccess;
import com.bifos.assistant.memory.application.dto.MemoryKindsCursor;
import com.bifos.assistant.memory.application.dto.MemoryKindsPage;
import com.bifos.assistant.memory.application.dto.MemorySearchCursor;
import com.bifos.assistant.memory.application.dto.MemorySearchPage;
import com.bifos.assistant.memory.application.dto.UndoableMerge;
import com.bifos.assistant.memory.domain.MemoryKinds;
import com.bifos.assistant.memory.application.QueryEmbedder;
import com.bifos.assistant.shared.config.ServiceTimeProperties;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.shared.util.ToolFailureText;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import com.bifos.assistant.mcp.registry.application.port.McpTool;
import java.util.Set;
import org.springframework.stereotype.Component;

/** 저장된 기억과 문서를 찾는 도구다. 사용자와 볼 수 있는 영역은 origin 실행이 정한다. */
@Component
@Slf4j
@RequiredArgsConstructor
public class McpMemorySearchTool implements McpTool<MemorySearchArguments> {
    private static final ToolFailureText SEARCH_RESTART = ToolFailureText.alternative(
        "검색 순위가 앞 페이지와 달라졌습니다.", "cursor 없이 다시 검색한다");
    private static final String SEARCH_RESTART_REASON = "search_restart";

    private final MemoryService memories;
    private final MemoryMerges merges;
    private final QueryEmbedder queryEmbedder;
    private final ServiceTimeProperties serviceTime;


    @Override
    public McpToolName name() {
        return McpToolName.MEMORY_SEARCH;
    }


    @Override
    public int order() {
        return 290;
    }


    @Override
    public Set<McpToolRule> rules() {
        return Set.of(McpToolRule.RETRYABLE, McpToolRule.MEMORY_JOB);
    }


    @Override
    public Class<MemorySearchArguments> arguments() {
        return MemorySearchArguments.class;
    }


    /** 제목만 반환한다. 본문 사용 기록은 뒤이은 성공한 {@code memory_read} 가 남긴다. */
    @Override
    public McpToolResult call(McpCaller caller, MemorySearchArguments arguments) {
        return arguments.kinds() == null ? byText(caller, arguments) : byKinds(caller, arguments);
    }


    private McpToolResult byText(McpCaller caller, MemorySearchArguments arguments) {
        String query = arguments.query();
        MemorySearchCursor cursor = arguments.cursor() == null ? MemorySearchCursor.first(query)
            : MemorySearchCursor.parse(arguments.cursor()).filter(parsed -> parsed.matches(query)).orElseThrow(McpArgumentsRejected::new);
        // 질문 임베딩은 검색의 2초 트랜잭션 밖에서 한다. 늦거나 실패하면 키워드 점수만 쓴다
        // 키워드만으로 매긴 검색의 다음 페이지는 같은 규칙으로 잇도록 임베딩하지 않는다
        Optional<float[]> queryVector = cursor.needsQueryVector() ? queryEmbedder.embed(query) : Optional.empty();
        MemoryAccess access = caller.memoryAccess(memories::accessOf);
        MemorySearchPage page;
        try {
            page = memories.searchFor(caller.user(), access, query, arguments.limit(), cursor, queryVector);
        } catch (ApiException ex) {
            if (ex.code() == ErrorCode.VALIDATION_FAILED) {
                throw new McpArgumentsRejected(SEARCH_RESTART, SEARCH_RESTART_REASON);
            }
            throw ex;
        }
        log.info("memory search executionId={} resultCount={} selector={}", caller.executionId(), page.items().size(), page.selector());
        Map<Long, UndoableMerge> undoable = merges.undoableMergesOf(caller.user(), access, page.items().stream().map(item -> item.id()).toList());
        List<MemoryTextMatches.Item> items = page.items().stream()
            .map(item -> new MemoryTextMatches.Item(item.id(), item.title(), item.revision(), serviceTimeOf(item.updatedAt()), item.kinds(),
                undoUntil(undoable.get(item.id()))))
            .toList();
        return McpToolResult.external(new MemoryTextMatches(items, page.nextCursor()));
    }


    /** 종류로 찾는다. 고르는 규칙과 받는 칸은 {@code docs/features/memory/career-doc-types/design.md} 의 「종류로 찾기」 가 갖는다. 종류는 로그에 남기지 않는다. */
    private McpToolResult byKinds(McpCaller caller, MemorySearchArguments arguments) {
        MemoryKinds kinds = new MemoryKinds(arguments.kinds());
        MemoryKindsCursor cursor = arguments.cursor() == null ? MemoryKindsCursor.first(kinds)
            : MemoryKindsCursor.parse(arguments.cursor(), kinds).orElseThrow(() -> new McpArgumentsRejected(SEARCH_RESTART, SEARCH_RESTART_REASON));
        MemoryAccess access = caller.memoryAccess(memories::accessOf);
        MemoryKindsPage page = memories.findByKinds(caller.user(), access, kinds, arguments.limit(), cursor);
        log.info("memory kinds search executionId={} resultCount={}", caller.executionId(), page.items().size());
        Map<Long, UndoableMerge> undoable = merges.undoableMergesOf(caller.user(), access, page.items().stream().map(item -> item.id()).toList());
        List<MemoryKindMatches.Item> items = page.items().stream()
            .map(item -> new MemoryKindMatches.Item(item.id(), item.title(), item.kinds(), serviceTimeOf(item.updatedAt()),
                undoUntil(undoable.get(item.id()))))
            .toList();
        return McpToolResult.external(new MemoryKindMatches(items, page.nextCursor()));
    }


    private @Nullable String undoUntil(@Nullable UndoableMerge merge) {
        return merge == null ? null : serviceTimeOf(merge.until());
    }


    private @Nullable String serviceTimeOf(@Nullable Instant at) {
        return at == null ? null : at.atZone(serviceTime.zone()).toOffsetDateTime().toString();
    }
}
