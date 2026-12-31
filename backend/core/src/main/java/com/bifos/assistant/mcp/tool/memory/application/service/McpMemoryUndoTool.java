package com.bifos.assistant.mcp.tool.memory.application.service;

import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.tool.followup.application.FollowUpRights;
import com.bifos.assistant.mcp.domain.McpToolRule;
import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.mcp.registry.application.port.McpTool;
import com.bifos.assistant.mcp.tool.memory.application.dto.MemoryUndoArguments;
import com.bifos.assistant.memory.application.MemoryService;
import com.bifos.assistant.memory.undo.application.dto.MemoryUndoResult;
import com.bifos.assistant.memory.undo.application.service.MemoryUndos;
import com.bifos.assistant.shared.domain.type.McpToolName;
import com.bifos.assistant.shared.util.ToolFailureText;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 합치기나 지우기를 되돌리는 MCP 도구다(docs/features/memory/memory-capture-rules/design.md 의 「되돌리기 도구」). 무엇을 언제 되돌릴지는 모델이 정하고, 서버는 요청자의 것인지와
 * 아직 되돌릴 수 있는지만 본다. 합치기를 되돌릴 수 있는 실행은 {@code memory_remember}, {@code knowledge_archive} 와 같고, 지우기는 {@code memory_forget} 처럼 사람이 시작한 실행에서만 되돌린다. 결과에 기억의 제목과 내용이 없다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class McpMemoryUndoTool implements McpTool<MemoryUndoArguments> {
    private final MemoryUndos undos;
    private final MemoryService memories;
    private final FollowUpRights rights;


    @Override
    public McpToolName name() {
        return McpToolName.MEMORY_UNDO;
    }


    @Override
    public int order() {
        return 425;
    }


    @Override
    public Set<McpToolRule> rules() {
        return Set.of(McpToolRule.WRITES_MEMORY, McpToolRule.MEMORY_JOB);
    }


    @Override
    public Class<MemoryUndoArguments> arguments() {
        return MemoryUndoArguments.class;
    }


    @Override
    public McpToolResult call(McpCaller caller, MemoryUndoArguments arguments) {
        MemoryUndoResult result = undos.undo(caller.user(), caller.memoryAccess(memories::accessOf), arguments.memoryId(), rights.fromPerson(caller));
        log.info("memory undo userId={} executionId={} outcome={}", caller.user().id(), caller.executionId(), result.outcome());
        return switch (result.outcome()) {
            case MERGE_UNDONE -> McpToolResult.text("합치기를 되돌렸다. 옛 문서(번호 "
                + result.restored().stream().map(String::valueOf).collect(Collectors.joining(", ")) + ")가 다시 쓰이고 합친 문서는 지웠다.");
            case FORGET_UNDONE -> McpToolResult.text("지우기를 되돌렸다. 번호 " + arguments.memoryId() + " 의 기억이 지우기 전으로 돌아왔다.");
            case ALREADY_UNDONE -> McpToolResult.text("이미 되돌린 것이다. 이번에 바뀐 것은 없다.");
            case PERSON_ONLY -> McpToolResult.failed(ToolFailureText.askUser("지운 기억은 사용자가 직접 말을 건 대화의 답에서만 되돌린다. 되돌리지 않았다."));
            case CHANGED -> McpToolResult.failed(changed(arguments.memoryId(), result));
            case EXPIRED -> McpToolResult.failed(ToolFailureText.alternative(
                "합친 지 24시간이 지나 옛 문서를 지웠다. 되돌리지 않았다.", "memory_read 로 합친 문서를 읽고, 그 문서를 고칠지 사용자에게 물을지 정한다"));
            case FORGET_EXPIRED -> McpToolResult.failed(ToolFailureText.askUser("지운 지 24시간이 지나 되돌릴 수 없다."));
            case ERASED -> McpToolResult.failed(ToolFailureText.askUser("이미 실제로 지워져 되돌릴 수 없다."));
            case NOT_FOUND -> McpToolResult.failed(ToolFailureText.alternative(
                "그 번호에는 되돌릴 합치기나 지우기가 없다.", "memory_search 결과에서 undoUntil 이 있는 문서의 번호로 다시 부른다"));
        };
    }


    /** 문서가 바뀌어 되돌리지 못한 답이다. 앞 버전은 그 문서를 고쳤을 때만 이력에 남고, 또 합쳤으면 합친 문서에 없어 끝까지 되돌릴 수 있을 때만 마지막 합치기를 먼저 되돌리는 길을 준다. */
    private static ToolFailureText changed(Long memoryId, MemoryUndoResult result) {
        Long currentId = result.currentId();
        String failure = "그 뒤에 문서가 바뀌었다. 되돌리면 바뀐 내용이 사라져 되돌리지 않았다.";
        String decide = ", 그 문서를 고칠지 사용자에게 물을지 정한다";
        if (currentId == null) {
            return ToolFailureText.alternative(failure, "memory_search 로 지금 문서를 찾아 memory_read 로 읽고" + decide);
        }
        String read = "memory_read 에 id " + currentId + " 를 주어 지금 문서를 읽고" + decide;
        if (currentId.equals(memoryId)) {
            return ToolFailureText.alternative(
                failure + " 사용자에게 이 까닭과, 지우지 않은 앞 버전을 기억 화면에서 그 문서를 펼쳐 「이력 보기」 로 볼 수 있다는 것을 알린다.", read);
        }
        String merged = failure + " 그 문서는 번호 " + currentId + " 의 문서에 또 합쳐졌다.";
        if (result.laterFirst()) {
            return ToolFailureText.alternative(merged + " 사용자에게 이 까닭을 알린다.",
                read + ". 앞 합치기까지 되돌리려면 memory_undo 에 memory_id " + currentId + " 를 먼저 주고, 되돌아온 뒤 번호 " + memoryId + " 로 다시 부른다");
        }
        return ToolFailureText.alternative(
            merged + " 마지막 합치기를 되돌려도 이 합치기는 되돌릴 수 없다. 사용자에게 이 까닭을 알린다.", read);
    }

}
