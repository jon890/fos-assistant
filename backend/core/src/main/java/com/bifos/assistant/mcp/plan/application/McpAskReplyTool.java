package com.bifos.assistant.mcp.plan.application;

import com.bifos.assistant.mcp.application.dto.McpToolDeclaration;
import com.bifos.assistant.usage.tree.application.dto.RunOrigin;
import com.bifos.assistant.mcp.application.McpToolService;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.application.port.WaitingAskReplies;
import com.bifos.assistant.orchestration.work.application.WorkDelegations;
import com.bifos.assistant.orchestration.work.application.dto.WorkOrigin;
import com.bifos.assistant.orchestration.subtask.domain.AskContent;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.util.ToolFailureText;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.QuotaScope;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * 사용자가 대화에 쓴 답을 맡은 에이전트의 질문에 넘기는 도구 {@code agent_ask_answer} 다(docs/features/agent/delegated-ask/design.md 의 「대화로
 * 답하기」).
 *
 * <p>그 글이 답인지, 어느 질문의 무슨 값인지는 비서가 정한다. 서버는 요청자의 그 대화의 열린 질문인지와 답의 모양만 본다. 이 답은 사람이 정한 값으로 남으므로
 * 질문이 올라온 뒤 사람이 보낸 글의 turn 만 부를 수 있다. 맡긴 그 turn 이 추측한 값을 넣거나, 결과를 전하는 자동 turn 이 바깥 글을 읽고 대신 답하지
 * 못하게 한다.
 */
@Service
@RequiredArgsConstructor
public class McpAskReplyTool {

    public static final String NAME = "agent_ask_answer";

    static final String ANSWERED = "답을 넘겼다. 그 에이전트가 멈춘 곳부터 이어 가고 결과는 이 대화에 따로 온다. 무엇으로 전했는지 한 줄로 알리고 답을 마친다. "
        + "답하지 않은 질문이 있었어도 사용자에게 다시 묻지 않는다. 그것은 맡은 에이전트가 정하거나 결과와 함께 알린다.";

    private static final String DESCRIPTION = "맡긴 일을 하던 에이전트가 올린 질문에 사용자가 이 대화에서 답했을 때, 그 답을 그 에이전트에게 넘긴다. 사용자가 카드에서 다시 고르지 않아도 멈춘 일이 이어진다. "
        + "work_id 와 ask_id 는 기다리는 질문 목록의 값을 쓴다. answers 는 그 질문 순서대로 질문마다 값 목록 하나다. 여러 개 고르기가 아니면 값은 하나다. "
        + "사용자의 말이 선택지 가운데 하나면 그 선택지 이름을, 아니면 사용자가 말한 내용을 쓴다. "
        + "답하지 않은 질문이 있어도 받은 답을 바로 넘긴다. 답하지 않은 질문의 값에는 「" + AskContent.UNANSWERED + "」 을 적는다. 값을 지어내지 않고 사용자에게 되묻지도 않는다. "
        + "어느 질문에도 답하지 않은 글이면 부르지 않는다.";

    private final WorkDelegations works;
    private final WaitingAskReplies replies;


    /** 사용자가 말한 답을 그 질문에 넘긴다. */
    public Map<String, Object> answer(McpCaller caller, Long workId, Long askId, List<List<String>> answers) {
        AgentExecution origin = caller.originExecution();
        if (works.kindOf(origin) != WorkOrigin.WORK || origin.questionMessageId() == null) {
            return notAllowed();
        }
        try {
            RunOrigin replier = new RunOrigin(caller.fromUnattendedWork(), Boolean.TRUE.equals(origin.viewOnly()),
                origin.quotaScope() == QuotaScope.EVALUATION);
            if (!replies.reply(caller.user().id(), origin.conversationId(), origin.questionMessageId(), replier, workId, askId, answers)) {
                return notAllowed();
            }
        } catch (ApiException ex) {
            String next = switch (ex.code()) {
                case VALIDATION_FAILED -> "질문 수와 값 수를 맞추고, 사용자가 답하지 않은 질문에는 「" + AskContent.UNANSWERED + "」 을 적어 다시 부른다";
                case ASK_ALREADY_ANSWERED -> "이미 받은 답으로 이어 가고 있다고 알린다. 다른 답으로 바꾸려면 agent_delegate_steps 의 replaces 로 고쳐 맡긴다";
                case ASK_CLOSED -> "그 일이 끝났다고 알린다. 계속하려면 답을 조건으로 적어 새로 맡긴다";
                default -> "기다리는 질문 목록의 work_id 와 ask_id 를 다시 확인한다";
            };
            return McpToolService.jsonFailure(failureBody(ex.code().name(), ex.getMessage()), ToolFailureText.alternative("답을 넘기지 못했다.", next));
        }
        return McpToolService.success(ANSWERED);
    }


    private static Map<String, Object> notAllowed() {
        String message = "질문이 올라온 뒤 사용자가 보낸 글에 답하는 중에만 쓴다.";
        return McpToolService.jsonFailure(failureBody("NOT_ALLOWED", message),
            ToolFailureText.alternative(message, "답을 짐작해 넣지 않는다. 질문을 그대로 두고 사용자의 답을 기다린다"));
    }


    private static Map<String, Object> failureBody(String code, String message) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", code);
        body.put("message", message);
        return body;
    }


    /** 도구 정의다. 길이 상한은 질문 카드({@link AskContent})와 같다. */
    public static McpToolDeclaration declaration() {
        Map<String, Object> values = Map.of("type", "array", "minItems", 1, "maxItems", AskContent.MAX_OPTIONS,
            "items", Map.of("type", "string", "minLength", 1, "maxLength", AskContent.MAX_TEXT));
        return new McpToolDeclaration(
            NAME, "Pass the user chat answer to a question a delegated agent is waiting on.",
            DESCRIPTION,
            Map.of(
                "type", "object",
                "additionalProperties", false,
                "properties", Map.of(
                    "work_id", Map.of("type", "integer"),
                    "ask_id", Map.of("type", "integer"),
                    "answers", Map.of("type", "array", "minItems", 1, "maxItems", AskContent.MAX_QUESTIONS, "items", values)),
                "required", List.of("work_id", "ask_id", "answers")));
    }
}
