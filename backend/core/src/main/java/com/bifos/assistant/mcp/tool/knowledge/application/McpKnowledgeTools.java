package com.bifos.assistant.mcp.tool.knowledge.application;

import com.bifos.assistant.shared.domain.type.McpToolName;
import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.mcp.registry.domain.McpArgumentsRejected;
import com.bifos.assistant.mcp.registry.domain.McpToolMethod;
import com.bifos.assistant.mcp.registry.domain.McpToolBean;
import com.bifos.assistant.mcp.tool.knowledge.application.dto.KnowledgeArchiveArguments;
import com.bifos.assistant.mcp.tool.knowledge.application.dto.KnowledgeWriteArguments;
import com.bifos.assistant.mcp.application.McpToolService;
import com.bifos.assistant.mcp.tool.memory.application.McpMemoryRemember;
import com.bifos.assistant.mcp.application.McpSimilarTopics;
import com.bifos.assistant.mcp.application.McpCaptureJudge;

import com.bifos.assistant.mcp.application.dto.CaptureOrigin;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.domain.McpToolRule;
import com.bifos.assistant.mcp.domain.MemorySaveStatus;
import com.bifos.assistant.memory.application.KnowledgeDocuments;
import com.bifos.assistant.memory.application.MemoryService;
import com.bifos.assistant.memory.domain.MemoryPlacement;
import com.bifos.assistant.memory.domain.MemoryTopics;
import com.bifos.assistant.memory.application.dto.KnowledgeArchiveRequest;
import com.bifos.assistant.memory.application.dto.KnowledgeResult;
import com.bifos.assistant.memory.application.dto.KnowledgeResult.Outcome;
import com.bifos.assistant.memory.application.dto.KnowledgeWriteRequest;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.profilehold.domain.MemoryHeldEditRefused;
import com.bifos.assistant.shared.util.ToolFailureText;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;

/**
 * 모델이 개인 지식 문서를 쓰고 보관하는 Control Plane MCP 도구 {@code knowledge_write}, {@code knowledge_archive} 의 정의와 처리다
 * (ADR-20261203 / personal-knowledge). 계약은 {@code docs/features/memory/memory/flow.md} 의 「지식 문서」 가 갖는다.
 *
 * <p>주인과 범위를 인자로 받지 않는다. 주인은 origin 실행의 사용자, 범위는 {@code USER} 다. 그래서 모델이 그룹 문서를 쓰는 길이 없다. 새 문서의 collection 은
 * 모델이 고르고 주지 않으면 {@code knowledge} 다. 그 실행이 받지 않는 collection 은 거절한다
 * ({@code docs/features/memory/memory-topic-thread/design.md} 의 「모델이 영역을 고르는 길(PR1)」). 출처와 상관없이 바로 쓰고, 출처 표시는 {@code memory_remember} 와 같은 {@link McpCaptureJudge} 로
 * 정한다(ADR-20261204 / memory-auto-save).
 */
@McpToolBean
@Slf4j
@RequiredArgsConstructor
public class McpKnowledgeTools {

    private static final ToolFailureText ENCRYPTION_UNAVAILABLE = ToolFailureText.askUser("지금은 지식 문서를 저장할 수 없다.");
    private static final ToolFailureText DAILY_LIMIT = ToolFailureText.askUser("오늘 정리의 상한에 닿았다. 남은 합치기와 보관은 다음 날 이어서 한다.");

    private final KnowledgeDocuments knowledge;
    private final MemoryService memories;
    private final McpSimilarTopics similarTopics;
    private final McpCaptureJudge judge;


    /** 새 문서를 만들거나 {@code memory_id} 의 문서를 고친다. */
    @McpToolMethod(name = McpToolName.KNOWLEDGE_WRITE, order = 580, lead = "Write, update, or merge a personal document of the user in a chosen memory area.",
        rules = {McpToolRule.WRITES_MEMORY, McpToolRule.MEMORY_JOB, McpToolRule.REPORTS_SAVE})
    public McpToolResult write(McpCaller caller, KnowledgeWriteArguments arguments) {
        // 합치기는 새 문서를 만드는 길이다. 하루 정리만 고치기 제안을 옮기려고 번호와 함께 준다
        if (arguments.replaces() != null && arguments.memoryId() != null && !caller.organizing()) {
            throw new McpArgumentsRejected();
        }
        AgentExecution origin = caller.originExecution();
        Long memoryId = arguments.memoryId();
        String documentKey = arguments.documentKey();
        String title = arguments.title();
        String content = arguments.content();
        String collection = arguments.collection();
        List<Long> replaces = arguments.replacedIds();
        String summary = arguments.summary() == null ? null : arguments.summary().strip();
        if (summary != null && summary.codePointCount(0, summary.length()) > Memory.SUMMARY_MAX) {
            return invalid(ToolFailureText.alternative("summary 는 200자까지다.", "길이에 맞게 고쳐 다시 부른다"));
        }
        if (collection != null && !MemoryPlacement.isCollectionKey(collection)) {
            return invalid(ToolFailureText.alternative("collection 은 소문자로 시작하는 key 다.", "받는 기억 영역 가운데 골라 다시 부른다"));
        }
        if (memoryId == null && MemoryTopics.reservedKey(documentKey)) {
            return invalid(ToolFailureText.alternative("memory- 로 시작하는 document_key 는 기억 몫이다.", "다른 document_key 로 다시 부른다"));
        }
        // 새 문서면 비슷한 주제가 있는지 먼저 본다. 기억과 지식 문서를 함께 본다. 합치기는 이미 대상을 골랐으므로 보지 않는다(스펙 DECISION15)
        // 번호로 고치기는 사용자 프로필 칸과만 본다(사용자 프로필 설계 「기억 저장 기준의 변경(PR1)」)
        if (!caller.organizing()) {
            Optional<McpToolResult> similar = memoryId == null && replaces.isEmpty()
                ? similarTopics.refuse(caller, caller.memoryAccess(memories::accessOf), documentKey, title, summary, content)
                : memoryId != null ? similarTopics.refuseProfileField(caller, title, summary, content) : Optional.empty();
            if (similar.isPresent()) {
                return similar.get();
            }
        }
        // 하루 정리 트리는 그 실행이 아니라 옮기는 제안과 합치는 옛 문서의 출처를 남긴다(설계 「하루 정리(PR2)」 의 쓰기)
        CaptureOrigin source = caller.organizing() ? judge.organizeOriginOf(caller, replaces) : judge.originOf(caller, origin);
        KnowledgeResult result;
        try {
            result = knowledge.write(caller.user(), caller.memoryAccess(memories::accessOf), new KnowledgeWriteRequest(
                documentKey, title, content, memoryId, origin.id(), origin.conversationId(), source.externalRead(),
                source.marks(), summary, replaces, collection, arguments.memoryKinds()), judge.organizeScopeOf(caller));
        } catch (MemoryHeldEditRefused refused) {
            return McpToolResult.failed(McpMemoryRemember.heldFailure(refused)).after(MemorySaveStatus.HELD.line());
        } catch (DataIntegrityViolationException ex) {
            // 같은 key 를 두 호출이 함께 넣으면 유일 색인이 막고 트랜잭션은 되돌려졌다. 같은 key 의 문서가 있다고 답한다
            return McpToolResult.failed(ToolFailureText.alternative(
                "같은 document_key 의 지식 문서가 이미 있다.", "memory_search 로 그 문서의 번호를 찾아 memory_id 로 고친다")).after(MemorySaveStatus.KEY_EXISTS.line());
        }
        log.info("knowledge write userId={} executionId={} outcome={}", caller.user().id(), origin.id(), result.outcome());
        return writeResult(result).after(statusOf(result.outcome()).line(result.memoryId(), result.kinds().keys(), result.notReplaced()));
    }


    /** 문서 하나를 보관한다. */
    @McpToolMethod(name = McpToolName.KNOWLEDGE_ARCHIVE, order = 590, lead = "Archive a knowledge document or memory so it can be restored later.",
        rules = {McpToolRule.WRITES_MEMORY, McpToolRule.MEMORY_JOB})
    public McpToolResult archive(McpCaller caller, KnowledgeArchiveArguments arguments) {
        AgentExecution origin = caller.originExecution();
        KnowledgeResult result = knowledge.archive(caller.user(), caller.memoryAccess(memories::accessOf), new KnowledgeArchiveRequest(
            arguments.memoryId(), origin.id(), origin.conversationId(), origin.conversationId() != null && judge.externalRead(origin.conversationId())),
            judge.organizeScopeOf(caller));
        log.info("knowledge archive userId={} executionId={} outcome={}", caller.user().id(), origin.id(), result.outcome());
        return archiveResult(result);
    }


    /**
     * 쓰기 결과마다의 저장 여부와 상태다. 결과를 더하고 짝을 빠뜨리면 컴파일되지 않는다. 보관만 내는 결과는 쓰기에서 나올 수 없다.
     */
    public static MemorySaveStatus statusOf(Outcome outcome) {
        return switch (outcome) {
            case CREATED -> MemorySaveStatus.CREATED;
            case UPDATED, UPDATED_HELD -> MemorySaveStatus.UPDATED;
            case KINDS_UPDATED -> MemorySaveStatus.KINDS_UPDATED;
            case ALREADY_KNOWN -> MemorySaveStatus.ALREADY_SAVED;
            case ARCHIVED_COPY -> MemorySaveStatus.ARCHIVED_COPY;
            case SUPERSEDED_COPY -> MemorySaveStatus.SUPERSEDED_COPY;
            case WRONG_TOOL -> MemorySaveStatus.WRONG_TOOL;
            case NOT_ALLOWED, COLLECTION_NOT_ALLOWED -> MemorySaveStatus.NOT_ALLOWED;
            case LINKED_RECORD -> MemorySaveStatus.LINKED_RECORD;
            case KEY_EXISTS -> MemorySaveStatus.KEY_EXISTS;
            case KEY_FORGOTTEN -> MemorySaveStatus.KEY_FORGOTTEN;
            case TARGET_NOT_FOUND -> MemorySaveStatus.TARGET_NOT_FOUND;
            case SECRET_REFUSED -> MemorySaveStatus.SECRET_REFUSED;
            case NO_SOURCE -> MemorySaveStatus.NO_SOURCE;
            case DAILY_LIMIT -> MemorySaveStatus.LIMIT;
            case ENCRYPTION_UNAVAILABLE -> MemorySaveStatus.UNAVAILABLE;
            case ARCHIVED, ALREADY_ARCHIVED, RESTORED_KEPT -> throw new IllegalStateException("not a write outcome: " + outcome);
        };
    }


    private static McpToolResult invalid(ToolFailureText failure) {
        return McpToolResult.failed(failure).after(MemorySaveStatus.INVALID_ARGUMENTS.line());
    }


    /** 쓰기 결과마다의 글과 {@code isError} 다. 저장 여부 줄은 부르는 쪽이 앞에 붙인다. */
    private static McpToolResult writeResult(KnowledgeResult result) {
        return switch (result.outcome()) {
            case CREATED -> done("지식 문서를 남겼다. 사용자 화면에 「지식에 남겼어요」 와 되돌리기가 보인다. 답에서 짧게 알린다."
                + replacedText(result) + (result.assignedKey() == null ? ""
                    : " 다른 영역의 문서도 그 document_key 를 써서 새 문서의 document_key 는 " + result.assignedKey() + " 이다. 이 문서를 가리킬 때 [["
                        + result.assignedKey() + "]] 를 쓴다."));
            case UPDATED -> done("지식 문서를 고쳤다. 이전 값은 이력에 남았다. 답에서 무엇을 바꿨는지 짧게 알린다.");
            case UPDATED_HELD -> done("지식 문서를 고쳤다. 이전 값은 이력에 남았다. 답에서 무엇을 바꿨는지 짧게 알린다." + McpMemoryRemember.HELD_NOTICE);
            case KINDS_UPDATED -> done(McpMemoryRemember.KINDS_UPDATED);
            case ALREADY_KNOWN -> done("이미 같은 내용이 저장돼 있다. 새로 남기지 않았다.");
            case ARCHIVED_COPY -> done(McpMemoryRemember.ARCHIVED_COPY);
            case SUPERSEDED_COPY -> McpToolResult.failed(McpMemoryRemember.SUPERSEDED_COPY);
            case WRONG_TOOL -> McpToolResult.failed(ToolFailureText.alternative(
                "이 번호는 문서가 아니라 기억이다. 고치지 않았다.", "새로 만들지 않고 memory_remember 에 같은 번호를 memory_id 로 주어 고친다"));
            case NOT_ALLOWED -> McpToolResult.failed(McpMemoryRemember.NOT_SAVED);
            case KEY_EXISTS -> result.memoryId() == null
                ? McpToolResult.failed(ToolFailureText.alternative("같은 document_key 의 문서가 이미 있다.", "다른 document_key 로 다시 부른다"))
                : McpToolResult.failed(ToolFailureText.alternative(
                    "같은 document_key 의 문서가 이미 있다(번호 " + result.memoryId() + ").", "그 번호를 memory_id 로 주어 고치거나 다른 document_key 로 다시 부른다"));
            case COLLECTION_NOT_ALLOWED -> McpToolResult.failed(ToolFailureText.alternative(
                "이 에이전트가 문서를 둘 수 없는 collection 이다.", "지시문의 받는 기억 영역 가운데 골라 다시 부른다"));
            case KEY_FORGOTTEN -> McpToolResult.failed(ToolFailureText.alternative(
                "같은 document_key 의 지식 문서를 사용자가 지웠고 아직 되돌릴 수 있다.", "다른 document_key 로 다시 부른다"));
            case TARGET_NOT_FOUND -> McpToolResult.failed(ToolFailureText.alternative(
                "고칠 지식 문서를 찾지 못했다. 고치지 않았다.", "memory_search 로 번호를 다시 찾아 그 번호로 고친다"));
            case SECRET_REFUSED -> done(McpToolService.SECRET_REFUSED);
            case ENCRYPTION_UNAVAILABLE -> McpToolResult.failed(ENCRYPTION_UNAVAILABLE);
            case NO_SOURCE -> McpToolResult.failed(ToolFailureText.alternative(
                "정리에서는 새 지식 문서를 만들지 않는다.", "같은 주제의 옛 문서나 남은 제안 번호를 replaces 에 주어 합치거나 옮긴다. 깨진 연결이 있는 문서만 그 memory_id 로 바로 고친다"));
            case LINKED_RECORD -> McpToolResult.failed(McpMemoryRemember.LINKED_RECORD_KEPT);
            case DAILY_LIMIT -> McpToolResult.failed(DAILY_LIMIT);
            case ARCHIVED, ALREADY_ARCHIVED, RESTORED_KEPT -> throw new IllegalStateException("not a write outcome: " + result.outcome());
        };
    }


    /** 보관 결과마다의 글과 {@code isError} 다. 저장 도구가 아니므로 저장 여부 줄이 없다. */
    private static McpToolResult archiveResult(KnowledgeResult result) {
        return switch (result.outcome()) {
            case ARCHIVED -> done("보관했다. 이제 어느 실행에도 들어가지 않는다. 사용자 화면에 「보관했어요」 와 되돌리기가 보인다. 답에서 보관했다고 알린다.");
            case ALREADY_ARCHIVED -> done("이미 보관한 것이다.");
            case RESTORED_KEPT -> done("사람이 되살린 문서라 보관하지 않았다. 그대로 둔다.");
            case TARGET_NOT_FOUND -> McpToolResult.failed(ToolFailureText.alternative(
                "보관할 지식 문서나 기억을 찾지 못했다.", "memory_search 로 번호를 찾아 다시 부른다"));
            case ENCRYPTION_UNAVAILABLE -> McpToolResult.failed(ENCRYPTION_UNAVAILABLE);
            case DAILY_LIMIT -> McpToolResult.failed(DAILY_LIMIT);
            default -> throw new IllegalStateException("not an archive outcome: " + result.outcome());
        };
    }


    /** 합치기 결과를 결과 글 끝에 붙인다. 대신하지 못한 번호는 첫 줄의 {@code not_replaced} 가 알린다. 합치기가 아니면 빈 글이다. */
    private static String replacedText(KnowledgeResult result) {
        return result.replaced().isEmpty() ? ""
            : " 옛 문서(번호 " + String.join(", ", result.replaced().stream().map(String::valueOf).toList()) + ")를 합쳐 대신했다.";
    }


    private static McpToolResult done(String text) {
        return new McpToolResult(text, false);
    }
}
