package com.bifos.assistant.orchestration.application;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.worklog.application.dto.WorkLogContext;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 실행 하나로 작업 기록 줄의 맥락을 만든다(ADR-20261203 / work-log). {@code worklog} 는 대화와 에이전트를 모르므로 대화 공개 번호와 그때
 * 에이전트 이름을 여기서 채운다. 화면은 대화를 공개 번호로만 가리킨다(ADR-025).
 */
@Component
@RequiredArgsConstructor
public class WorkLogContexts {

    private final ConversationRepository conversations;
    private final AgentRepository agents;


    /** 그 실행의 사용자, 에이전트, 대화, 실행 번호다. 지운 에이전트와 대화는 비운다. */
    public WorkLogContext of(AgentExecution execution) {
        return new WorkLogContext(
            execution.userId(),
            execution.agentId(),
            execution.agentId() == null ? null : agents.findById(execution.agentId()).map(Agent::name).orElse(null),
            execution.conversationId() == null ? null
                : conversations.findById(execution.conversationId()).map(Conversation::publicId).orElse(null),
            execution.id());
    }
}
