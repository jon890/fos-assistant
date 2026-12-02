package com.bifos.assistant.chat.turn.application;

import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import java.util.Objects;
import com.bifos.assistant.agent.application.AgentService;
import com.bifos.assistant.agent.application.dto.AgentLabel;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.turn.application.dto.DelegationLine;
import com.bifos.assistant.chat.turn.application.dto.MentionMarks;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 사용자가 {@code @} 로 바로 맡긴 실행을 가리고 읽는다(ADR-20261112 / mention-delegation).
 *
 * <p>맡김 실행은 대화의 실행 가운데 부모가 없고 에이전트가 대화의 에이전트와 다른 실행이다. 대화의 에이전트는 바뀌지 않으므로 보통
 * turn, 자동 turn, 예약 turn, 먼저 살펴보기는 모두 대화의 에이전트로 돈다. 칸을 따로 두지 않는다.
 */
@Component
@RequiredArgsConstructor
class MentionLines {
    private final AgentExecutionRepository executions;
    private final AgentService agents;


    /** 그 대화의 맡김 실행이다. 번호순이다. 대화의 에이전트가 없는 옛 대화는 비어 있다. */
    List<AgentExecution> of(Conversation conversation) {
        if (conversation.agentId() == null) {
            return List.of();
        }
        return executions.findByConversationIdAndParentExecutionIdIsNullAndAgentIdNotOrderByIdAsc(
            conversation.id(), conversation.agentId());
    }


    /**
     * 다시 만들 답이나 질문이 맡김이면 거절한다. 다시 만들기는 대화의 에이전트와 session 으로 돌기 때문이다. 맡김을 다시 하려면
     * 다시 {@code @} 로 보낸다.
     *
     * @param previousAnswer 다시 만들 답. 답 없는 질문을 다시 시도하면 null
     * @throws ApiException {@code VALIDATION_FAILED}
     */
    void requireRegenerable(Conversation conversation, ChatMessage previousAnswer, ChatMessage question) {
        MentionMarks mentions = marks(conversation);
        boolean mentionAnswer = previousAnswer != null
            && previousAnswer.executionId() != null
            && mentions.answers().containsKey(previousAnswer.executionId());
        if (mentionAnswer || mentions.questions().containsKey(question.id())) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "a delegated answer cannot be regenerated");
        }
    }


    /** 대화 이력의 질문 줄과 답 줄에 붙일 값이다. 맡김이 없으면 에이전트를 읽지 않는다. */
    MentionMarks marks(Conversation conversation) {
        return marksOf(of(conversation));
    }


    /**
     * {@link #marks(Conversation)} 를 그 줄들로 좁힌다. 나눠 받은 이력이 받은 줄의 답 실행과 질문 줄만 묻는다(chat-paging 스펙 REQ7).
     * 빈 {@code in} 절을 피하려고 없는 쪽은 쓰이지 않는 번호 0 으로 묻는다.
     */
    MentionMarks marks(Conversation conversation, List<ChatMessage> lines) {
        List<Long> executionIds = lines.stream().map(ChatMessage::executionId).filter(Objects::nonNull).distinct().toList();
        List<Long> questionIds = lines.stream().filter(line -> line.role() == MessageRole.USER).map(ChatMessage::id).toList();
        if (conversation.agentId() == null || executionIds.isEmpty() && questionIds.isEmpty()) {
            return MentionMarks.NONE;
        }
        return marksOf(executions.findMentionsAmong(
            conversation.id(), conversation.agentId(), orNone(executionIds), orNone(questionIds)));
    }


    private static List<Long> orNone(List<Long> ids) {
        return ids.isEmpty() ? List.of(0L) : ids;
    }


    private MentionMarks marksOf(List<AgentExecution> mentions) {
        if (mentions.isEmpty()) {
            return MentionMarks.NONE;
        }
        Map<Long, Agent> found = agents.byIds(mentions.stream().map(AgentExecution::agentId).toList());
        Map<Long, DelegationLine> questions = new HashMap<>();
        Map<Long, AgentLabel> answers = new HashMap<>();
        for (AgentExecution mention : mentions) {
            AgentLabel label = AgentLabel.of(found.get(mention.agentId()));
            answers.put(mention.id(), label);
            if (mention.questionMessageId() != null) {
                questions.put(
                    mention.questionMessageId(), new DelegationLine(mention.id(), null, mention.status(), label));
            }
        }
        return new MentionMarks(questions, answers);
    }
}
