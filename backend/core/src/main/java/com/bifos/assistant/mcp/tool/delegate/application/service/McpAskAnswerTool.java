package com.bifos.assistant.mcp.tool.delegate.application.service;

import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.mcp.registry.application.port.McpTool;
import com.bifos.assistant.mcp.tool.delegate.application.dto.AgentAskAnswerArguments;
import com.bifos.assistant.mcp.tool.delegate.application.dto.DelegateFailure;
import com.bifos.assistant.mcp.tool.delegate.application.port.WaitingAskReplies;
import com.bifos.assistant.orchestration.subtask.domain.AskContent;
import com.bifos.assistant.orchestration.work.application.WorkDelegations;
import com.bifos.assistant.orchestration.work.application.dto.WorkOrigin;
import com.bifos.assistant.shared.domain.type.McpToolName;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.util.ToolFailureText;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.QuotaScope;
import com.bifos.assistant.usage.tree.application.dto.RunOrigin;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 사용자가 대화에 쓴 답을 맡은 에이전트의 질문에 넘기는 도구 {@code agent_ask_answer} 다(docs/features/agent/delegated-ask/design.md 의 「대화로 답하기」).
 *
 * <p>그 글이 답인지, 어느 질문의 무슨 값인지는 비서가 정한다. 서버는 요청자의 그 대화의 열린 질문인지와 답의 모양만 본다. 이 답은 사람이 정한 값으로 남으므로
 * 질문이 올라온 뒤 사람이 보낸 글의 turn 만 부를 수 있다. 맡긴 그 turn 이 추측한 값을 넣거나, 결과를 전하는 자동 turn 이 바깥 글을 읽고 대신 답하지
 * 못하게 한다.
 */
@Component
@RequiredArgsConstructor
public class McpAskAnswerTool implements McpTool<AgentAskAnswerArguments> {
    private static final String ANSWERED = "답을 넘겼다. 그 에이전트가 멈춘 곳부터 이어 가고 결과는 이 대화에 따로 온다. 무엇으로 전했는지 한 줄로 알리고 답을 마친다. "
        + "답하지 않은 질문이 있었어도 사용자에게 다시 묻지 않는다. 그것은 맡은 에이전트가 정하거나 결과와 함께 알린다.";
    private static final String NOT_ALLOWED = "질문이 올라온 뒤 사용자가 보낸 글에 답하는 중에만 쓴다.";

    private final WorkDelegations works;
    private final WaitingAskReplies replies;


    @Override
    public McpToolName name() {
        return McpToolName.AGENT_ASK_ANSWER;
    }


    @Override
    public int order() {
        return 111;
    }


    @Override
    public String lead() {
        return "Pass the user chat answer to a question a delegated agent is waiting on.";
    }


    @Override
    public Class<AgentAskAnswerArguments> arguments() {
        return AgentAskAnswerArguments.class;
    }


    /** 사용자가 말한 답을 그 질문에 넘긴다. */
    @Override
    public McpToolResult call(McpCaller caller, AgentAskAnswerArguments arguments) {
        AgentExecution origin = caller.originExecution();
        if (works.kindOf(origin) != WorkOrigin.WORK || origin.questionMessageId() == null) {
            return notAllowed();
        }
        RunOrigin replier = new RunOrigin(caller.fromUnattendedWork(), Boolean.TRUE.equals(origin.viewOnly()), origin.quotaScope() == QuotaScope.EVALUATION);
        try {
            return replies.reply(caller.user().id(), origin.conversationId(), origin.questionMessageId(), replier, arguments.workId(), arguments.askId(), arguments.values())
                ? McpToolResult.text(ANSWERED) : notAllowed();
        } catch (ApiException ex) {
            return refusal(ex);
        }
    }


    private static McpToolResult refusal(ApiException refused) {
        String next = switch (refused.code()) {
            case VALIDATION_FAILED -> "질문 수와 값 수를 맞추고, 사용자가 답하지 않은 질문에는 「" + AskContent.UNANSWERED + "」 을 적어 다시 부른다";
            case ASK_ALREADY_ANSWERED -> "이미 받은 답으로 이어 가고 있다고 알린다. 다른 답으로 바꾸려면 agent_delegate_steps 의 replaces 로 고쳐 맡긴다";
            case ASK_CLOSED -> "그 일이 끝났다고 알린다. 계속하려면 답을 조건으로 적어 새로 맡긴다";
            default -> "기다리는 질문 목록의 work_id 와 ask_id 를 다시 확인한다";
        };
        return McpToolResult.failed(new DelegateFailure(refused.code().name(), refused.getMessage()), ToolFailureText.alternative("답을 넘기지 못했다.", next));
    }


    private static McpToolResult notAllowed() {
        return McpToolResult.failed(new DelegateFailure("NOT_ALLOWED", NOT_ALLOWED),
            ToolFailureText.alternative(NOT_ALLOWED, "답을 짐작해 넣지 않는다. 질문을 그대로 두고 사용자의 답을 기다린다"));
    }
}
