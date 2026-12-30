package com.bifos.assistant.mcp.tool.memory.application;

import com.bifos.assistant.shared.domain.type.McpToolName;
import com.bifos.assistant.mcp.registry.domain.McpArgumentsRejected;
import com.bifos.assistant.mcp.tool.account.application.service.SecretRefusals;
import com.bifos.assistant.mcp.tool.memory.application.dto.MemoryRememberArguments;
import com.bifos.assistant.mcp.application.McpToolService;
import com.bifos.assistant.mcp.application.McpSimilarTopics;
import com.bifos.assistant.mcp.application.McpCaptureJudge;
import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.mcp.domain.McpToolRule;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.mcp.application.dto.CaptureOrigin;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.domain.MemorySaveStatus;
import com.bifos.assistant.shared.util.ToolFailureText;
import com.bifos.assistant.memory.application.MemoryCaptureService;
import com.bifos.assistant.memory.application.MemoryService;
import com.bifos.assistant.memory.application.dto.MemoryAccess;
import com.bifos.assistant.memory.application.dto.MemoryRememberOutcome;
import com.bifos.assistant.memory.application.dto.MemoryRememberRequest;
import com.bifos.assistant.memory.application.dto.MemoryRememberResult;
import com.bifos.assistant.memory.domain.MemoryCollection;
import com.bifos.assistant.memory.domain.MemoryChangeNote;
import com.bifos.assistant.memory.domain.MemoryPlacement;
import com.bifos.assistant.memory.profilehold.application.MemoryHeldRevisions;
import com.bifos.assistant.memory.profilehold.domain.MemoryHeldEditRefused;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import com.bifos.assistant.mcp.registry.application.port.McpTool;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * Control Plane MCP 도구 {@code memory_remember} 의 정의와 처리다(ADR-20261204 / memory-auto-save). 계약은 {@code docs/features/memory/memory/flow.md} 의
 * 「에이전트가 기억을 남기는 길」 이 갖는다.
 */
@Component
@Slf4j
@RequiredArgsConstructor
public class McpMemoryRemember implements McpTool<MemoryRememberArguments> {
    /** {@code memory_remember} 의 본문 길이 상한이다. */
    public static final int MEMORY_CONTENT_MAX = MemoryHeldRevisions.MEMORY_CONTENT_MAX;
    /** 가림이 있는 기억을 고쳐 칸 구절을 다시 붙였을 때 결과 글 끝에 붙이는 줄이다. */
    public static final String HELD_NOTICE = " 칸 구절은 프로필로 옮기는 중이라 그대로 두었다. 바꾸거나 지우려면 user_profile_update 를 쓴다.";

    /** 본문을 두고 종류만 바꾼 결과 글이다. 기억과 지식 문서 도구가 함께 쓴다. */
    public static final String KINDS_UPDATED = "종류만 바꿨다. 본문과 요약은 그대로다. 지금 종류는 첫 줄의 kinds 이고, kinds 가 없으면 종류가 없다. "
        + "답에서 종류를 바꿨다고 짧게 알리고 내용을 저장했다고 하지 않는다.";
    public static final String ARCHIVED_COPY = "같은 글이나 고칠 문서가 보관돼 있다. 아무것도 바꾸지 않았다. 저장되지 않았고 지금은 쓰이지 않는다고 알리고, "
        + "사용자가 기억 화면에서 되살릴 수 있다고 안내한다.";
    public static final ToolFailureText SUPERSEDED_COPY = ToolFailureText.askUser(
        "같은 글이나 고칠 문서를 다른 문서가 대신하고 있어 지금은 쓰이지 않는다. 아무것도 바꾸지 않았고 저장되지 않았다.");
    /** 받지 않는 영역에 같은 글이 있을 때다. 있다는 사실을 알리지 않는다. */
    public static final ToolFailureText NOT_SAVED = ToolFailureText.askUser("이 에이전트는 이 내용을 저장하지 못했다.");
    /** 하루 정리가 묶음을 쓰거나 합치려 한 결과 글이다. 기억과 지식 문서 도구가 함께 쓴다. */
    public static final ToolFailureText LINKED_RECORD_KEPT = ToolFailureText.alternative(
        "제목이 「딸린 기록:」 으로 시작하는 문서는 하루 정리에서 읽고 보관만 할 수 있다. 아무것도 쓰지 않았다.",
        "이 문서를 고치거나 합치는 호출을 다시 하지 않는다. 끝난 것이면 knowledge_archive 로 보관하고 아니면 그대로 둔다");

    public static final int MEMORY_TITLE_MAX = 200;

    private final MemoryService memories;
    private final MemoryCaptureService memoryCaptures;
    private final McpCaptureJudge judge;
    private final McpSimilarTopics similarTopics;
    private final SecretRefusals refusals;


    @Override
    public McpToolName name() {
        return McpToolName.MEMORY_REMEMBER;
    }


    @Override
    public int order() {
        return 280;
    }


    @Override
    public Set<McpToolRule> rules() {
        return Set.of(McpToolRule.WRITES_MEMORY, McpToolRule.MEMORY_JOB, McpToolRule.REPORTS_SAVE);
    }


    @Override
    public Class<MemoryRememberArguments> arguments() {
        return MemoryRememberArguments.class;
    }


    /**
     * 사람에 관한 사실 하나를 바로 저장하고 그 결과를 글로 돌려준다(ADR-20261204 / memory-auto-save). 첫 줄은 저장 여부다. 결과마다의 글과 {@code isError} 는 이
     * 메서드 끝의 {@code switch} 가 갖는다.
     *
     * <p>주인은 origin 실행의 사용자다. 출처와 상관없이 저장하고, 실행 기록으로 정한 출처 표시를 남긴다.
     */
    @Override
    public McpToolResult call(McpCaller caller, MemoryRememberArguments arguments) {
        // 합치기는 새 기억을 만드는 길이다. 하루 정리만 고치기 제안을 옮기려고 번호와 함께 준다
        if (arguments.replaces() != null && arguments.memoryId() != null && !caller.organizing()) {
            throw new McpArgumentsRejected();
        }
        AgentExecution origin = caller.originExecution();
        MemoryAccess access = caller.memoryAccess(memories::accessOf);
        // 개인 지식 collection 은 모든 에이전트가 받지만 기억 항목을 두는 곳이 아니다. 그것만 받는 에이전트는 기억을 남길 수 없다
        if (access.collections().stream().allMatch(MemoryCollection.KNOWLEDGE.key()::equals)) {
            return McpToolResult.failed(ToolFailureText.askUser("이 에이전트는 기억을 남길 수 없다.")).after(MemorySaveStatus.NOT_ALLOWED.line());
        }
        Long memoryId = arguments.memoryId();
        String collection = arguments.collection();
        List<Long> replaces = arguments.replacedIds();
        String title = arguments.title().strip();
        String content = arguments.content().strip();
        if (!within(title, 1, MEMORY_TITLE_MAX)) {
            return invalid(ToolFailureText.alternative("title 은 1자부터 200자까지다.", "길이에 맞게 고쳐 다시 부른다"));
        }
        if (!within(content, 1, MEMORY_CONTENT_MAX)) {
            return invalid(ToolFailureText.alternative("content 는 1자부터 2000자까지다.", "길이에 맞게 고쳐 다시 부른다"));
        }
        String summary = arguments.summary() == null ? null : arguments.summary().strip();
        if (summary != null && !within(summary, 0, Memory.SUMMARY_MAX)) {
            return invalid(ToolFailureText.alternative("summary 는 200자까지다.", "길이에 맞게 고쳐 다시 부른다"));
        }
        String changeNote = MemoryChangeNote.oneLine(arguments.changeNote());
        if (MemoryChangeNote.tooLong(changeNote)) {
            return invalid(ToolFailureText.alternative("change_note 는 " + MemoryChangeNote.MAX + "자까지다.", "길이에 맞게 고쳐 다시 부른다"));
        }
        if (collection != null && !MemoryPlacement.isCollectionKey(collection)) {
            return invalid(ToolFailureText.alternative("collection 은 소문자로 시작하는 key 다.", "collection 없이 다시 부른다"));
        }
        if (MemoryCollection.KNOWLEDGE.key().equals(collection)) {
            return invalid(ToolFailureText.alternative("지식은 이 도구로 남기지 않는다.", "knowledge_write 로 지식 문서를 남긴다"));
        }
        // 새 기억이면 비슷한 주제가 있는지 먼저 본다. 고치기와 합치기는 이미 대상을 골랐으므로 보지 않는다(스펙 DECISION15)
        // 번호로 고치기는 사용자 프로필 칸과만 본다(사용자 프로필 설계 「기억 저장 기준의 변경(PR1)」)
        if (!caller.organizing()) {
            Optional<McpToolResult> similar = memoryId == null && replaces.isEmpty()
                ? similarTopics.refuse(caller, access, null, title, summary, content)
                : memoryId != null ? similarTopics.refuseProfileField(caller, title, summary, content) : Optional.empty();
            if (similar.isPresent()) {
                return similar.get();
            }
        }
        // 하루 정리 트리는 그 실행이 아니라 옮기는 제안과 합치는 옛 기억의 출처를 남긴다(설계 「하루 정리(PR2)」 의 쓰기)
        CaptureOrigin source = caller.organizing() ? judge.organizeOriginOf(caller, replaces) : judge.originOf(caller, origin);
        MemoryRememberResult remembered;
        try {
            remembered = memoryCaptures.remember(
                caller.user(),
                access,
                new MemoryRememberRequest(
                    title,
                    content,
                    summary,
                    collection,
                    memoryId,
                    origin.id(),
                    origin.conversationId(),
                    source.externalRead(),
                    replaces,
                    source.marks(),
                    arguments.memoryKinds(), changeNote),
                judge.organizeScopeOf(caller));
        } catch (MemoryHeldEditRefused refused) {
            return McpToolResult.failed(heldFailure(refused)).after(MemorySaveStatus.HELD.line());
        }
        log.info("memory remember userId={} executionId={} outcome={}", caller.user().id(), origin.id(), remembered.outcome());
        McpToolResult result = remembered.outcome() == MemoryRememberOutcome.SECRET_REFUSED
            ? done(refusals.textFor(caller, title, summary, content, changeNote))
            : resultOf(remembered, caller.organizing());
        return result.after(statusOf(remembered.outcome()).line(remembered.memoryId(), remembered.kinds().keys(), remembered.notReplaced()));
    }


    /** 저장 결과마다의 저장 여부와 상태다. 결과를 더하고 짝을 빠뜨리면 컴파일되지 않는다. */
    public static MemorySaveStatus statusOf(MemoryRememberOutcome outcome) {
        return switch (outcome) {
            case REMEMBERED -> MemorySaveStatus.CREATED;
            case UPDATED, UPDATED_HELD -> MemorySaveStatus.UPDATED;
            case KINDS_UPDATED -> MemorySaveStatus.KINDS_UPDATED;
            case ALREADY_KNOWN -> MemorySaveStatus.ALREADY_SAVED;
            case ARCHIVED_COPY -> MemorySaveStatus.ARCHIVED_COPY;
            case SUPERSEDED_BEFORE -> MemorySaveStatus.SUPERSEDED_COPY;
            case WRONG_TOOL -> MemorySaveStatus.WRONG_TOOL;
            case NOT_ALLOWED, COLLECTION_NOT_ALLOWED -> MemorySaveStatus.NOT_ALLOWED;
            case LINKED_RECORD -> MemorySaveStatus.LINKED_RECORD;
            case UPDATE_TARGET_NOT_FOUND -> MemorySaveStatus.TARGET_NOT_FOUND;
            case SECRET_REFUSED -> MemorySaveStatus.SECRET_REFUSED;
            case NO_SOURCE -> MemorySaveStatus.NO_SOURCE;
            case DAILY_LIMIT -> MemorySaveStatus.LIMIT;
            case ENCRYPTION_UNAVAILABLE -> MemorySaveStatus.UNAVAILABLE;
        };
    }


    /** 종류만 바꾼 결과다. 첫 줄은 저장 도구와 같은 저장 여부 줄이다. */
    public static McpToolResult kindsResult(MemoryRememberResult result) {
        return resultOf(result, false).after(statusOf(result.outcome()).line(result.memoryId(), result.kinds().keys(), List.of()));
    }


    private static McpToolResult invalid(ToolFailureText failure) {
        return McpToolResult.failed(failure).after(MemorySaveStatus.INVALID_ARGUMENTS.line());
    }


    /** 결과마다의 글과 {@code isError} 다. 저장 여부 줄은 부르는 쪽이 앞에 붙인다. */
    static McpToolResult resultOf(MemoryRememberResult remembered, boolean organizing) {
        return switch (remembered.outcome()) {
            case REMEMBERED -> done(
                "기억했다. 사용자 화면에 「기억했어요」 와 되돌리기가 보인다. 답에서 무엇을 기억했는지 짧게 알린다." + replacedText(remembered));
            case UPDATED -> done("기존 기억을 고쳤다. 이전 값은 이력에 남았다. 사용자 화면에 「기억을 고쳤어요」 와 바뀐 곳이 보인다. 답에서 고쳤다고 짧게 알리고 바뀐 본문을 길게 옮기지 않는다. 다른 지침이 알리라고 한 것은 그대로 알린다.");
            case UPDATED_HELD -> done("기존 기억을 고쳤다. 이전 값은 이력에 남았다. 사용자 화면에 「기억을 고쳤어요」 와 바뀐 곳이 보인다. 답에서 고쳤다고 짧게 알리고 바뀐 본문을 길게 옮기지 않는다. 다른 지침이 알리라고 한 것은 그대로 알린다." + HELD_NOTICE);
            case KINDS_UPDATED -> done(KINDS_UPDATED);
            case ALREADY_KNOWN -> done("이미 같은 내용이 저장돼 있다. 새로 남기지 않았다." + replacedText(remembered));
            case ARCHIVED_COPY -> done(ARCHIVED_COPY);
            case SUPERSEDED_BEFORE -> McpToolResult.failed(SUPERSEDED_COPY);
            case WRONG_TOOL -> McpToolResult.failed(ToolFailureText.alternative(
                "이 번호는 기억이 아니라 문서다. 고치지 않았다.", "새로 만들지 않고 knowledge_write 에 같은 번호를 memory_id 로 주어 고친다"));
            case NOT_ALLOWED -> McpToolResult.failed(NOT_SAVED);
            // 하루 정리는 영역을 비우면 거절하므로 collection 없이 다시 부르라고 하지 않는다
            case COLLECTION_NOT_ALLOWED -> McpToolResult.failed(organizing
                ? ToolFailureText.alternative("정리의 새 기억은 받는 기억 영역 가운데 하나를 collection 으로 주어야 한다.", "지시문의 받는 기억 영역 가운데 주제에 맞는 영역을 골라 다시 부른다")
                : ToolFailureText.alternative("이 에이전트가 쓸 수 없는 collection 이다.", "지시문의 받는 기억 영역 가운데 골라 다시 부르거나 collection 없이 다시 부른다"));
            case UPDATE_TARGET_NOT_FOUND -> McpToolResult.failed(ToolFailureText.alternative(
                "고칠 기억을 찾지 못했다. 고치지 않았다.", "memory_search 로 번호를 다시 찾아 그 번호로 고친다"));
            case SECRET_REFUSED -> done(McpToolService.SECRET_REFUSED);
            case ENCRYPTION_UNAVAILABLE -> McpToolResult.failed(ToolFailureText.askUser("지금은 기억을 저장할 수 없다."));
            case NO_SOURCE -> McpToolResult.failed(ToolFailureText.alternative(
                "정리에서는 새 기억을 만들지 않는다.", "같은 주제의 옛 기억이나 남은 제안 번호를 replaces 에 주어 합치거나 옮긴다"));
            case LINKED_RECORD -> McpToolResult.failed(LINKED_RECORD_KEPT);
            case DAILY_LIMIT -> McpToolResult.failed(ToolFailureText.askUser("오늘 정리의 상한에 닿았다. 남은 합치기와 보관은 다음 날 이어서 한다."));
        };
    }


    /**
     * 비서가 가림이 있는 기억을 고치지 못한 결과 글이다. 기억과 지식 문서의 고침, 기억 지우기의 일부 지우기가 함께 쓴다
     * (docs/features/memory/user-profile/design.md 의 「가린 글로 읽기(PR2)」).
     */
    public static ToolFailureText heldFailure(MemoryHeldEditRefused refused) {
        return switch (refused.reason()) {
            case STALE -> ToolFailureText.askUser("이 기억은 다시 나누는 중이라 잠시 뒤 고칠 수 있다. 고치지 않았다.");
            case UNSPLIT -> ToolFailureText.askUser("이 기억은 프로필 칸과 섞여 있어 고칠 수 없다. 사용자에게 기억 화면에서 이 기억을 고쳐 달라고 알린다.");
            case TOO_LONG -> ToolFailureText.alternative(
                "프로필로 옮기는 중인 칸 구절을 다시 붙이면 본문이 상한을 넘어 고치지 않았다.", "본문을 " + refused.contentMax() + "자 안으로 줄여 다시 부른다");
        };
    }


    /** 합치기 결과를 결과 글 끝에 붙인다. 대신하지 못한 번호는 첫 줄의 {@code not_replaced} 가 알린다. 합치기가 아니면 빈 글이다. */
    private static String replacedText(MemoryRememberResult remembered) {
        return remembered.replaced().isEmpty() ? ""
            : " 옛 기억(번호 " + remembered.replaced().stream().map(String::valueOf).collect(Collectors.joining(", ")) + ")을 대신했다.";
    }


    private static McpToolResult done(String text) {
        return new McpToolResult(text, false);
    }


    private static boolean within(String text, int min, int max) {
        int length = text.codePointCount(0, text.length());
        return length >= min && length <= max;
    }
}
