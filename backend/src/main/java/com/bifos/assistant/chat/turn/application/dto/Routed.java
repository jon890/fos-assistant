package com.bifos.assistant.chat.turn.application.dto;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.attachment.domain.ChatAttachment;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.ReplyRef;
import java.time.Instant;
import java.util.List;

/**
 * 이 turn 이 속한 대화와 에이전트다.
 * {@code attached} 는 판정을 통과해 이 메시지에 묶을 첨부이고 없으면 빈 목록이다.
 * {@code command} 는 이름을 확인한 스킬 커맨드이고 커맨드가 아니면 null 이다.
 * {@code created} 는 이 요청이 새로 만든 대화인지다.
 * {@code reply} 는 검사를 통과한 답장으로 집은 것이고 답장이 아니면 null 이다(스펙 chat-reference).
 */
public record Routed(
    Conversation conversation,
    Agent agent,
    List<ChatAttachment> attached,
    SkillCommand command,
    Instant requestReceivedAt,
    boolean created,
    ReplyRef reply) {

    public Routed(
        Conversation conversation,
        Agent agent,
        List<ChatAttachment> attached,
        SkillCommand command,
        Instant requestReceivedAt,
        boolean created) {
        this(conversation, agent, attached, command, requestReceivedAt, created, null);
    }


    /** 실행 직전에 다시 읽은 에이전트로 요청 경로를 채운다. */
    public Routed withAgent(Agent current) {
        return new Routed(conversation, current, attached, command, requestReceivedAt, created, reply);
    }
}
