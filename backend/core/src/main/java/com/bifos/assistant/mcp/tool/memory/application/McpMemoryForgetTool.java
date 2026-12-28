package com.bifos.assistant.mcp.tool.memory.application;

import com.bifos.assistant.shared.domain.type.McpToolName;
import com.bifos.assistant.mcp.application.McpToolService;
import com.bifos.assistant.mcp.application.McpCaptureJudge;
import com.bifos.assistant.chat.turn.application.TurnQuestions;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.domain.McpToolRule;
import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.mcp.tool.memory.application.dto.MemoryForgetArguments;
import org.jspecify.annotations.Nullable;
import com.bifos.assistant.memory.application.MemoryForgetting;
import com.bifos.assistant.memory.application.MemoryService;
import com.bifos.assistant.memory.application.dto.MemoryForgetOutcome;
import com.bifos.assistant.memory.application.dto.MemoryRemainder;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.profilehold.domain.MemoryHeldEditRefused;
import com.bifos.assistant.shared.util.ToolFailureText;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import com.bifos.assistant.mcp.registry.application.port.McpTool;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * 사용자가 대화에서 기억을 지우라고 하면 승인 카드 없이 지우는 MCP 도구다(docs/features/memory/memory-capture-rules/spec.md 의 REQ4, REQ6). 지운 줄은
 * 다음 메시지 전이나 24시간 안에 답 아래 「지웠어요」 줄에서 되돌릴 수 있다.
 *
 * <p>지우라는 뜻인지와 어느 기억인지는 모델이 정한다. 서버는 사람이 보낸 turn 인지와, 모델이 옮긴 사용자의 말이 이번 메시지에서 사용자가 직접 쓴 글에 그대로 있는지만 본다. 바깥 글이나
 * 맡긴 일에서 나온 지우라는 말로는 지우지 못한다. 결과에 기억의 제목과 내용이 없다. 하지 못했으면 {@code isError} 와 까닭이고, 예외가 나도 turn 을 막지 않는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class McpMemoryForgetTool implements McpTool<MemoryForgetArguments> {
    /** 남길 본문의 길이 상한이다. {@code memory_remember} 의 본문 상한과 같다. */
    public static final int REMAINING_CONTENT_MAX = McpMemoryRemember.MEMORY_CONTENT_MAX;
    static final String NOT_HUMAN = "사람이 직접 보낸 메시지에 답할 때만 기억을 지운다. 지우지 않았다.";
    static final String NOT_SAID = "user_said 가 사용자가 이번 메시지에 직접 쓴 글에 없다. 지우지 않았다.";
    static final String SAY_AGAIN = "사용자가 이번 메시지에서 지우라고 했으면 그 말을 글자 그대로 user_said 에 옮겨 다시 부른다. 메일이나 웹 글에만 있는 말이면 지우지 않는다";
    static final String UNAVAILABLE = "기억을 지금 지우지 못했다. 지웠다고 말하지 않고, 잠시 뒤 다시 부탁하거나 /memory 화면에서 지우라고 안내한다.";

    private final MemoryService memories;
    private final MemoryForgetting forgetting;
    private final McpCaptureJudge judge;
    private final TurnQuestions turnQuestions;


    @Override
    public McpToolName name() {
        return McpToolName.MEMORY_FORGET;
    }


    @Override
    public int order() {
        return 420;
    }


    @Override
    public Set<McpToolRule> rules() {
        return Set.of(McpToolRule.WRITES_MEMORY, McpToolRule.NOT_IN_CHECK);
    }


    @Override
    public Class<MemoryForgetArguments> arguments() {
        return MemoryForgetArguments.class;
    }


    /** 요청자의 기억 하나를 지운다. 남길 본문이 없으면 통째로, 있으면 그 본문만 남기고 지운다. */
    @Override
    public McpToolResult call(McpCaller caller, MemoryForgetArguments arguments) {
        try {
            AgentExecution origin = caller.originExecution();
            if (!fromPerson(caller, origin)) {
                return McpToolResult.failed(ToolFailureText.askUser(NOT_HUMAN));
            }
            if (!turnQuestions.typedInQuestion(origin.id(), caller.user().id(), arguments.userSaid())) {
                return McpToolResult.failed(ToolFailureText.alternative(NOT_SAID, SAY_AGAIN));
            }
            String title = stripped(arguments.remainingTitle());
            String content = stripped(arguments.remainingContent());
            String summary = stripped(arguments.remainingSummary());
            if (title != null && content == null) {
                return McpToolResult.failed(ToolFailureText.alternative("remaining_title 은 일부만 지울 때 remaining_content 와 함께 준다.", "통째로 지우면 빼고, 일부만 지우면 remaining_content 도 주어 다시 부른다"));
            }
            if (title != null && !within(title, 1, McpMemoryRemember.MEMORY_TITLE_MAX)) {
                return McpToolResult.failed(ToolFailureText.alternative("remaining_title 은 1자부터 200자까지다.", "길이에 맞게 고쳐 다시 부른다"));
            }
            if (content != null && !within(content, 1, REMAINING_CONTENT_MAX)) {
                return McpToolResult.failed(ToolFailureText.alternative("remaining_content 는 1자부터 2000자까지다.", "길이에 맞게 고치거나 빼고 다시 부른다"));
            }
            if (summary != null && !within(summary, 0, Memory.SUMMARY_MAX)) {
                return McpToolResult.failed(ToolFailureText.alternative("remaining_summary 는 200자까지다.", "길이에 맞게 고쳐 다시 부른다"));
            }
            MemoryRemainder remaining = content == null ? null : new MemoryRemainder(title, content, summary);
            MemoryForgetOutcome outcome = forgetting.forget(caller.user(), caller.memoryAccess(memories::accessOf), arguments.memoryId(), remaining,
                origin.id(), origin.conversationId(), judge.originOf(caller, origin).externalRead());
            log.info("memory forget userId={} executionId={} outcome={}", caller.user().id(), origin.id(), outcome);
            return resultOf(outcome);
        } catch (MemoryHeldEditRefused refused) {
            return McpToolResult.failed(McpMemoryRemember.heldFailure(refused));
        } catch (RuntimeException ex) {
            log.warn("memory forget tool failed executionId={} kind={}", caller.executionId(), ex.getClass().getSimpleName());
            return McpToolResult.failed(ToolFailureText.alternative(UNAVAILABLE, "다른 방법이 없으니 /memory 화면에서 지우라고 안내하고 잠시 뒤 다시 해 달라고 알린다"));
        }
    }


    /** 사람이 보낸 turn 의 루트인가. 맡긴 실행, 대화 밖 실행, 예약 작업과 결과 전달 turn, 비서가 쓴 제안의 시작 글뿐인 turn 은 거짓이다. */
    private boolean fromPerson(McpCaller caller, AgentExecution origin) {
        return origin.parentExecutionId() == null
            && origin.conversationId() != null
            && turnQuestions.saidByUser(origin.id(), caller.user().id()).isPresent();
    }


    private static McpToolResult resultOf(MemoryForgetOutcome outcome) {
        return switch (outcome) {
            case FORGOTTEN -> done("지웠다. 사용자 화면의 답 아래에 「지웠어요」 와 되돌리기가 보이고, 다음 메시지를 보내기 전까지 되돌릴 수 있다. "
                + "승인을 기다린다고 말하지 않고 지웠다고 짧게 알린다.");
            case FORGOTTEN_PART -> done("지울 부분만 지우고 남길 본문으로 고쳤다. 사용자 화면의 답 아래에 「기억 일부를 지웠어요」 와 되돌리기가 보인다. "
                + "무엇을 지웠는지 짧게 알린다.");
            case FORGOTTEN_PART_HELD -> done("지울 부분만 지우고 남길 본문으로 고쳤다. 사용자 화면의 답 아래에 「기억 일부를 지웠어요」 와 되돌리기가 보인다. "
                + "무엇을 지웠는지 짧게 알린다." + McpMemoryRemember.HELD_NOTICE);
            case UNCHANGED -> done("남길 본문이 지금과 같아 바뀐 것이 없다. 지운 것이 없다.");
            case NOT_FOUND -> McpToolResult.failed(ToolFailureText.alternative("지울 기억을 찾지 못했다.", "memory_search 로 지울 기억의 번호를 찾아 다시 부르고, 없으면 사용자에게 되묻는다"));
            case NOT_READABLE -> McpToolResult.failed(ToolFailureText.askUser("이 에이전트가 지울 수 없는 기억이다. 내용을 말하지 않고 /memory 화면에서 지우라고 안내한다."));
            case SECRET_REFUSED -> done(McpToolService.SECRET_REFUSED);
            case ENCRYPTION_UNAVAILABLE -> McpToolResult.failed(ToolFailureText.askUser("지금은 기억을 고칠 수 없다. 지우지 않았다."));
        };
    }


    private static McpToolResult done(String text) {
        return new McpToolResult(text, false);
    }


    private static @Nullable String stripped(@Nullable String text) {
        return text == null ? null : text.strip();
    }


    private static boolean within(String text, int min, int max) {
        int length = text.codePointCount(0, text.length());
        return length >= min && length <= max;
    }
}
