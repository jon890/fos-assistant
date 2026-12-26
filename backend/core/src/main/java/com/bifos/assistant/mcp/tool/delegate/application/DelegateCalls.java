package com.bifos.assistant.mcp.tool.delegate.application;

import com.bifos.assistant.chat.attachment.application.SentTextAttachments;
import com.bifos.assistant.chat.attachment.application.dto.SentTextHandover;
import com.bifos.assistant.mcp.application.McpToolService;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.mcp.tool.delegate.application.dto.DelegateFailure;
import com.bifos.assistant.orchestration.work.application.dto.WorkCreated;
import com.bifos.assistant.shared.util.ToolFailureText;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.DelegationKey;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 맡기고 읽고 멈추는 도구가 함께 쓰는 넘기기와 키, 거절의 답이다. */
@Component
@RequiredArgsConstructor
public class DelegateCalls {
    /** 두 맡기기 도구가 함께 쓰는, 모델 단계를 고르는 기준의 지시문 파일이다. */
    static final String TIER = "agent_delegate_choice";
    private static final String NOT_FOUND = "일이나 하위 작업을 찾을 수 없습니다.";
    private static final String NOT_ALLOWED = "work_id 와 subtask_id 는 대화 답에서 맡긴 일에만 쓴다.";

    private final SentTextAttachments sentTexts;


    SentTextHandover handOver(McpCaller caller, String agentCode) {
        AgentExecution origin = caller.originExecution();
        return sentTexts.handOver(caller.user().id(), origin.conversationId(), origin.treeRootId(), agentCode, McpToolService.SERVER_FAILURE_NEXT);
    }


    static McpToolResult handoverFailure(SentTextHandover sent) {
        return McpToolResult.failed(new DelegateFailure(sent.code(), sent.message()), ToolFailureText.alternative(sent.message(), sent.next()));
    }


    /** 같은 호출을 알아보는 키다. 실행의 profile 과 서명한 {@code _fos_ctx} 의 세 값으로 만든다(ADR-032 「{@code delegation_key}」). */
    static DelegationKey keyOf(McpCaller caller) {
        return DelegationKey.of(caller.originExecution().profileName(), caller.context().rootSessionId(), caller.context().sessionId(), caller.context().toolCallId());
    }


    static String workKey(DelegationKey key) {
        return "tool:" + key.value();
    }


    static McpToolResult refusal(WorkCreated created) {
        String next = switch (created.refusal()) {
            case AGENT_UNAVAILABLE, AGENT_DISABLED -> "맡기지 않고 직접 처리하거나 다른 에이전트에 맡긴다";
            case NOT_FOUND -> "agent_status 를 인자 없이 불러 번호를 다시 읽는다";
            case APPROVED_RUNNING -> "승인한 작업이 끝난 뒤 다시 부른다";
            case REDELEGATION_LIMIT -> "더 맡기지 않고 직접 할 수 있는 만큼 한 뒤 못 한 것과 까닭을 사용자에게 말한다";
            default -> "고쳐서 다시 부른다";
        };
        return McpToolResult.failed(new DelegateFailure(created.refusal().name(), created.detail()), ToolFailureText.alternative(created.detail(), next));
    }


    static McpToolResult notAllowed() {
        return McpToolResult.failed(new DelegateFailure("NOT_ALLOWED", NOT_ALLOWED), ToolFailureText.alternative(NOT_ALLOWED, "execution_id 로 묻거나 멈춘다"));
    }


    static McpToolResult notFound() {
        return McpToolResult.failed(new DelegateFailure("NOT_FOUND", NOT_FOUND),
            ToolFailureText.alternative(NOT_FOUND, "agent_status 를 인자 없이 불러 번호를 다시 읽는다"));
    }
}
