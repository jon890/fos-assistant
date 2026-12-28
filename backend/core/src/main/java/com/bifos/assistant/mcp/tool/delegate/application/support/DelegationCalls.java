package com.bifos.assistant.mcp.tool.delegate.application.support;

import com.bifos.assistant.chat.attachment.application.SentTextAttachments;
import com.bifos.assistant.chat.attachment.application.dto.SentTextHandover;
import com.bifos.assistant.instruction.domain.InstructionCatalog;
import com.bifos.assistant.mcp.application.McpToolService;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.mcp.registry.application.dto.ToolVariant;
import com.bifos.assistant.mcp.tool.delegate.application.dto.DelegateFailure;
import com.bifos.assistant.orchestration.work.application.dto.WorkCreated;
import com.bifos.assistant.shared.util.ToolFailureText;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.DelegationKey;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 일을 맡기는 도구 둘이 함께 쓰는, 원문 넘기기와 같은 호출을 알아보는 키, 거절의 답이다. */
@Component
@RequiredArgsConstructor
public class DelegationCalls {
    /** 두 도구의 설명이 함께 쓰는, 모델 단계를 고르는 기준이다. */
    public static final ToolVariant.Shared TIER = new ToolVariant.Shared("tier-rules", InstructionCatalog.DELEGATION_TIER_RULES);

    private final SentTextAttachments sentTexts;


    public SentTextHandover handOver(McpCaller caller, String agentCode) {
        AgentExecution origin = caller.originExecution();
        return sentTexts.handOver(caller.user().id(), origin.conversationId(), origin.treeRootId(), agentCode, McpToolService.SERVER_FAILURE_NEXT);
    }


    public static McpToolResult handoverFailure(SentTextHandover sent) {
        return McpToolResult.failed(new DelegateFailure(sent.code(), sent.message()), ToolFailureText.alternative(sent.message(), sent.next()));
    }


    /** 같은 호출을 알아보는 키다. 실행의 profile 과 서명한 {@code _fos_ctx} 의 세 값으로 만든다(ADR-032 "{@code delegation_key}"). */
    public static DelegationKey keyOf(McpCaller caller) {
        return DelegationKey.of(caller.originExecution().profileName(), caller.context().rootSessionId(), caller.context().sessionId(), caller.context().toolCallId());
    }


    public static String workKey(DelegationKey key) {
        return "tool:" + key.value();
    }


    public static McpToolResult refusal(WorkCreated created) {
        String next = switch (created.refusal()) {
            case AGENT_UNAVAILABLE, AGENT_DISABLED -> "맡기지 않고 직접 처리하거나 다른 에이전트에 맡긴다";
            case NOT_FOUND -> "agent_status 를 인자 없이 불러 번호를 다시 읽는다";
            case APPROVED_RUNNING -> "승인한 작업이 끝난 뒤 다시 부른다";
            case PURCHASE_NOT_REPLACEABLE -> "하던 구매를 바꾸는 것이면 agent_stop 의 subtask_id 로 멈추고, 결과가 STOPPED 나 ALREADY_ENDED 일 때만 work_id 와 replaces 없이 purchase_scope 를 적어 새 일로 맡긴다. "
                + "APPROVED_RUNNING, PAYMENT_SENT, PAYMENT_DEFERRED 면 새로 맡기지 않고 그 사실을 알린다. 하던 일에 구매를 더하는 것이면 멈추지 않고 새 일로 맡긴다";
            case REDELEGATION_LIMIT -> "더 맡기지 않고 직접 할 수 있는 만큼 한 뒤 못 한 것과 까닭을 사용자에게 말한다";
            default -> "고쳐서 다시 부른다";
        };
        return McpToolResult.failed(new DelegateFailure(created.refusal().name(), created.detail()), ToolFailureText.alternative(created.detail(), next));
    }
}
