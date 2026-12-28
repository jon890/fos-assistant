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
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/** 저장된 기억이나 문서의 본문을 하나 또는 여러 개 읽는 도구다. 사용자와 볼 수 있는 영역은 origin 실행이 정한다. */
@Component
@Slf4j
@RequiredArgsConstructor
public class McpMemoryReadTool implements McpTool<MemoryReadArguments> {
    /**
     * 여러 항목을 실을 때 결과 하나의 글자 수 상한이다. Hermes 는 MCP 결과가 50,000자를 넘으면 앞 1,500자만 모델에 주므로 줄바꿈과 따옴표가 두 글자로 세지는
     * 몫을 남긴다(hermes/docs/contract/sandbox.md 의 「큰 도구 결과의 저장」).
     */
    static final int MAX_CHARS = 40_000;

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
        List<Long> ids = arguments.ids();
        MemoryAccess access = caller.memoryAccess(memories::accessOf);
        if (ids.size() == 1) {
            return read(caller, access, ids.getFirst(), arguments.fingerprint()).map(text -> {
                recordRead(caller, ids.getFirst());
                return new McpToolResult(text, false);
            }).orElseGet(McpMemoryReadTool::unreadable);
        }
        return readAll(caller, access, ids, arguments.fingerprint());
    }


    /**
     * 여러 항목을 번호 줄로 나눠 한 결과에 싣는다. {@link #MAX_CHARS} 를 넘길 항목부터는 싣지 않고 다시 부를 번호로 알린다. 싣지 않은 항목은 읽은 기록을 남기지
     * 않는다.
     */
    private McpToolResult readAll(McpCaller caller, MemoryAccess access, List<Long> ids, boolean fingerprint) {
        StringBuilder text = new StringBuilder();
        List<Long> missing = new ArrayList<>();
        List<Long> loaded = new ArrayList<>();
        int next = 0;
        while (next < ids.size()) {
            Long id = ids.get(next);
            Optional<String> found = read(caller, access, id, fingerprint);
            if (found.isEmpty()) {
                missing.add(id);
            } else {
                String block = "[기억 " + id + "]\n" + found.get() + "\n\n";
                // 첫 항목은 길어도 싣는다. 싣지 않으면 다시 불러도 같은 자리에서 멈춘다
                if (!text.isEmpty() && text.length() + block.length() > MAX_CHARS) {
                    break;
                }
                text.append(block);
                loaded.add(id);
            }
            next++;
        }
        if (text.isEmpty()) {
            return unreadable();
        }
        // 중간 항목에서 실패하면 모델은 앞 항목도 받지 못한다. 결과를 다 만든 뒤에 남긴다
        loaded.forEach(id -> recordRead(caller, id));
        if (!missing.isEmpty()) {
            text.append("[읽을 수 없는 번호: ").append(joined(missing)).append("]\n");
        }
        if (next < ids.size()) {
            text.append("[글이 길어 싣지 못한 번호: ").append(joined(ids.subList(next, ids.size()))).append(". 아직 읽지 않았다. 읽으려면 ids 로 다시 부른다]\n");
        }
        return new McpToolResult(text.toString().strip(), false);
    }


    /** 항목 하나의 본문과 덧붙이는 줄이다. 볼 수 없으면 비어 있다. */
    private Optional<String> read(McpCaller caller, MemoryAccess access, Long id, boolean fingerprint) {
        CurrentUser user = caller.user();
        try {
            Memory memory = memories.bodyFor(user, access, id);
            // 지식 문서면 본문의 [[key]] 를 번호로 푼 줄을 덧붙인다. 지문은 본문만 해시하고 덧붙인 줄 뒤에 둔다
            String body = memories.contentOf(memory);
            return Optional.of(body + knowledge.appendixOf(user, access, memory)
                + (caller.organizing() ? knowledge.selfLinkOf(memory) : "") + MemoryKindArguments.lineOf(memory.kinds())
                + (fingerprint ? MemoryFingerprint.lineOf(body) : ""));
        } catch (ApiException ex) {
            if (ex.code() == ErrorCode.MEMORY_NOT_FOUND) {
                return Optional.empty();
            }
            throw ex;
        }
    }


    /**
     * 본문을 낸 항목만 도구 호출 id 와 함께 남긴다. 작업 과정의 「기억을 떠올렸어요」 줄이 이 줄로 제목을 붙이고, 끝내지 못한 하루 정리의 다음 실행이 이 줄로 남은
     * 문서를 정한다.
     */
    private void recordRead(McpCaller caller, Long id) {
        log.info("memory read userId={} memoryId={} executionId={}", caller.user().id(), id, caller.executionId());
        ContextSourceRef read = new ContextSourceRef("MEMORY_READ", "memory:" + id, "INLINE", "UNKNOWN");
        contextSourceWriter.append(caller.executionId(), read, caller.context().toolCallId());
    }


    private static McpToolResult unreadable() {
        return McpToolResult.failed(ToolFailureText.alternative("Memory 항목을 읽을 수 없습니다.", "memory_search 로 다른 항목을 찾는다"));
    }


    private static String joined(List<Long> ids) {
        return ids.stream().map(String::valueOf).collect(Collectors.joining(", "));
    }
}
