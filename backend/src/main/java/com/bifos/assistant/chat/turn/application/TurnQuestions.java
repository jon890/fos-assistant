package com.bifos.assistant.chat.turn.application;

import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.RoomLines;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.usage.execution.application.ExecutionQuestions;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 사람이 보낸 turn 의 실행에서 그 질문을 읽는다(ADR-20261007 / memory-remember). */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class TurnQuestions {
    private final ExecutionQuestions questions;
    private final ChatMessageRepository messages;


    /**
     * 그 실행이 사람이 보낸 turn 이면 질문 원문을 낸다.
     *
     * <p>질문이 그 사용자가 보낸 {@code USER} 메시지가 아니면 없는 것으로 본다. 줄이 어긋나도 바로 저장으로 넘어가지 않게 한다.
     *
     * @param userId 그 실행의 사용자
     */
    public Optional<String> questionOf(Long executionId, Long userId) {
        return questions
            .messageIdOf(executionId)
            .flatMap(messages::findById)
            .filter(message -> message.role() == MessageRole.USER)
            .filter(message -> Objects.equals(message.senderUserId(), userId))
            .map(ChatMessage::content);
    }


    /**
     * 그 대화에 기본 대화의 옮긴 줄을 답장으로 집은 사용자 메시지가 있는가. 옮긴 줄은 다른 대화에서 사람 없이 돈 실행의 답이라 그 글이
     * 이 대화의 입력에 들어갔다. 본문이 암호화될 수 있어 집은 줄을 읽은 뒤 머리를 본다.
     */
    public boolean repliedToTransfer(Long conversationId) {
        List<Long> picked = messages.findReplyMessageIdsOf(conversationId);
        return !picked.isEmpty() && messages.findAllById(picked).stream().anyMatch(RoomLines::isTransfer);
    }


    /** 그 대화에 사람의 질문 없이 Hermes 로 보낸 루트 실행이 있는가. 그 실행의 입력은 이력으로 같은 session 에 남는다. */
    public boolean hasRunWithoutQuestion(Long conversationId) {
        return questions.hasRunWithoutQuestion(conversationId);
    }
}
